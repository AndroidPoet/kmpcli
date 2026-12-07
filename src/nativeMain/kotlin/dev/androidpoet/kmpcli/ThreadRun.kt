package dev.androidpoet.kmpcli

import dev.androidpoet.kmpcli.agent.AgentCommand
import dev.androidpoet.kmpcli.agent.Conversation
import dev.androidpoet.kmpcli.agent.SessionSpec
import dev.androidpoet.kmpcli.agent.Step
import dev.androidpoet.kmpcli.agent.agentNamed
import dev.androidpoet.kmpcli.agent.session
import dev.androidpoet.kmpcli.cli.BUILD_FILES
import dev.androidpoet.kmpcli.cli.CHECKPOINT_COMMAND
import dev.androidpoet.kmpcli.cli.CONVENTION_SOURCES
import dev.androidpoet.kmpcli.cli.includedModules
import dev.androidpoet.kmpcli.cli.threadRules
import dev.androidpoet.kmpcli.model.ApprovalDecision
import dev.androidpoet.kmpcli.model.PermissionMode
import dev.androidpoet.kmpcli.model.ThreadEvent
import dev.androidpoet.kmpcli.model.ThreadInfo
import dev.androidpoet.kmpcli.model.ThreadJson
import dev.androidpoet.kmpcli.model.TurnStatus
import dev.androidpoet.kmpcli.model.isEphemeral
import dev.androidpoet.kmpcli.model.titleFor
import dev.androidpoet.kmpcli.service.Activity
import dev.androidpoet.kmpcli.service.Attention
import dev.androidpoet.kmpcli.service.NOTIFY_VARIABLE
import dev.androidpoet.kmpcli.service.Reply
import dev.androidpoet.kmpcli.service.TurnReplay
import dev.androidpoet.kmpcli.service.notifyCommand
import kotlinx.serialization.json.JsonObject
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** How long an agent that was asked to stop a turn has before its process is ended. */
private val STOP_GRACE = 2.seconds

private enum class Phase {
    Idle,

    /** The working tree is being checkpointed; the prompt goes to the agent after that. */
    Starting,

    /** The agent is working on the turn. */
    Running,

    /** The agent is done; the working tree is being checkpointed again to see what changed. */
    Settling,
}

/**
 * One thread inside the background service: owns the agent process, writes the thread's log
 * and passes it on to the terminals attached. Nothing here waits: the service calls in when
 * the agent or a checkpoint has output, and when a terminal asks for something.
 *
 * Checkpoints are taken by a second kmpcli process, because git can take seconds on a large
 * repository and every other thread would stand still meanwhile.
 */
internal class ThreadRun(
    private val store: Store,
    thread: ThreadInfo,
    /** The kmpcli executable, for checkpoints. */
    private val self: String,
    private val guard: Guard?,
) {
    var thread: ThreadInfo = thread
        private set

    private val clients = ArrayList<Connection>()

    /** The environment of the terminal that attached last; agents are started with it. */
    private var environment: List<String> = emptyList()
    private var process: AgentProcess? = null

    /** Set whenever [process] is. */
    private lateinit var conversation: Conversation
    private var phase = Phase.Idle
    private var checkpointing: AgentProcess? = null
    private var checkpointLine: String? = null
    private var queuedPrompt: String? = null

    /** A stop asked for before the prompt reached the agent. */
    private var stopQueued = false

    /** The terminal that typed the running turn's prompt. */
    private var author: Connection? = null

    /** The terminal whose leaving stops the running turn, if the turn is tied to one. */
    private var tiedTo: Connection? = null

    /** The agent was asked to stop the turn; from this moment on its process is ended instead. */
    private var deadline: TimeMark? = null

    /** The checkpoint taken when the running turn started; null outside a git repository. */
    private var before: String? = null
    private var lastStatus = TurnStatus.Failed

    /** The process has a setting it only reads at start, and it was changed during a turn. */
    private var restartWhenIdle = false
    private val replay = TurnReplay()
    private val openApprovals = HashSet<String>()

    /** What the service has to watch for this thread. */
    val descriptors: List<Int> get() = listOfNotNull(process?.output, checkpointing?.output)

    /** Nobody is watching and nothing is running: the service can forget the thread. */
    val finished: Boolean get() = clients.isEmpty() && phase == Phase.Idle

    val activity: Activity
        get() =
            when {
                phase == Phase.Idle -> Activity.Idle
                openApprovals.isNotEmpty() -> Activity.NeedsApproval
                else -> Activity.Running
            }

    fun attach(client: Connection, wanted: ThreadInfo, environment: List<String>) {
        this.environment = environment
        if (wanted.mode != thread.mode) setMode(wanted.mode)
        if (wanted.model != thread.model) setModel(wanted.model)
        clients += client
        client.send(Reply.Attached(thread, turnActive = phase != Phase.Idle))
        replay.events.forEach { client.send(Reply.Event(it, echo = true)) }
    }

    fun detach(client: Connection) {
        clients -= client
        if (author === client) author = null
        if (tiedTo === client) stop()
        // An agent nobody is talking to is not kept; the next turn resumes it in a new process.
        if (finished) closeProcess()
    }

    fun prompt(client: Connection, text: String, tied: Boolean) {
        if (phase != Phase.Idle) {
            client.send(Reply.Refused("a turn is already running in this thread"))
            return
        }
        thread = thread.copy(title = thread.title.ifEmpty { titleFor(text) }, updatedAt = nowMillis())
        store.save(thread)
        author = client
        tiedTo = client.takeIf { tied }
        queuedPrompt = text
        stopQueued = false
        phase = Phase.Starting
        if (!checkpoint(since = null)) begin(null)
    }

    /** Asks the agent to stop the turn. */
    fun interrupt() {
        when (phase) {
            Phase.Starting -> stopQueued = true
            Phase.Running -> apply(conversation.onCommand(AgentCommand.Interrupt))
            else -> {}
        }
    }

    /**
     * Stops the turn: the agent is asked, and if the turn is still running a moment later its
     * process is ended. False if no turn was running.
     */
    fun stop(): Boolean {
        when (phase) {
            Phase.Starting -> stopQueued = true
            Phase.Running -> {
                apply(conversation.onCommand(AgentCommand.Interrupt))
                if (phase == Phase.Running && deadline == null) deadline = TimeSource.Monotonic.markNow() + STOP_GRACE
            }
            else -> return false
        }
        return true
    }

    /** Stops the turn without waiting for the agent. */
    fun stopNow() {
        // Asked first all the same, so that the turn is recorded as interrupted rather than failed.
        if (stop() && phase == Phase.Running) agentGone()
    }

    /** Whether [onTime] has something to do soon. */
    val hasDeadline: Boolean get() = deadline != null

    /** Called every little while as long as [hasDeadline]. */
    fun onTime() {
        if (phase == Phase.Running && deadline?.hasPassedNow() == true) agentGone()
    }

    fun approve(approvalId: String, decision: ApprovalDecision) {
        // Whoever answers first decides; a later answer finds nothing open.
        if (approvalId in openApprovals) apply(conversation.onCommand(AgentCommand.Approval(approvalId, decision)))
    }

    /** An agent that reads its permission mode at start gets a new process for the next turn. */
    fun setMode(mode: PermissionMode) {
        if (process != null && !conversation.onMode(mode)) {
            if (phase == Phase.Idle) closeProcess() else restartWhenIdle = true
        }
        thread = thread.copy(mode = mode)
        if (thread.title.isNotEmpty()) store.save(thread)
    }

    /** An agent is told its model when it starts, so the next turn gets a new process. */
    fun setModel(model: String?) {
        if (process != null) {
            if (phase == Phase.Idle) closeProcess() else restartWhenIdle = true
        }
        thread = thread.copy(model = model)
        if (thread.title.isNotEmpty()) store.save(thread)
    }

    /** Reads whatever of [descriptors] is in [readable]. */
    fun onReady(readable: Set<Int>) {
        // Decided before anything is read: handling one may start a process whose descriptor
        // has the number of one closed a moment ago.
        val agent = process?.takeIf { it.output in readable }
        val checkpoint = checkpointing?.takeIf { it.output in readable }
        if (checkpoint != null) {
            val lines = checkpoint.receive()
            if (lines == null) {
                checkpoint.close()
                checkpointing = null
                checkpointed(checkpointLine?.takeIf { it.isNotBlank() })
            } else if (checkpointLine == null) {
                checkpointLine = lines.firstOrNull()
            }
        }
        if (agent != null && agent === process) {
            val lines = agent.receive()
            if (lines == null) {
                agentGone()
            } else {
                for (line in lines) {
                    runCatching { ThreadJson.decodeFromString<JsonObject>(line) }.getOrNull()?.let { apply(conversation.onLine(it)) }
                }
            }
        }
    }

    /** Stops everything, for a service that is exiting. */
    fun shutdown() {
        stopNow()
        closeProcess()
        checkpointing?.close()
        checkpointing = null
    }

    /** Starts a checkpoint of the working tree. False if it could not be started. */
    private fun checkpoint(since: String?): Boolean {
        checkpointLine = null
        checkpointing =
            try {
                AgentProcess(self, listOfNotNull(CHECKPOINT_COMMAND, thread.id, since), directory = thread.cwd)
            } catch (error: SpawnError) {
                null
            }
        return checkpointing != null
    }

    private fun checkpointed(line: String?) {
        when (phase) {
            Phase.Starting -> begin(line)
            Phase.Settling -> settle(line?.let { runCatching { ThreadJson.decodeFromString<ThreadEvent>(it) }.getOrNull() })
            else -> {}
        }
    }

    /** Hands the waiting prompt to the agent, starting one if none is running. */
    private fun begin(checkpoint: String?) {
        val text = queuedPrompt ?: return
        queuedPrompt = null
        before = checkpoint
        try {
            if (process?.isAlive() != true) start()
        } catch (error: SpawnError) {
            closeProcess()
            phase = Phase.Running
            emit(ThreadEvent.UserMessage(text))
            emit(ThreadEvent.TurnCompleted(TurnStatus.Failed, error.message))
            finishTurn()
            return
        }
        phase = Phase.Running
        apply(conversation.onCommand(AgentCommand.Prompt(text)))
        if (stopQueued) stop()
    }

    private fun start() {
        closeProcess()
        val claude = environment.firstOrNull { it.startsWith("KMPCLI_AGENT=") }?.substringAfter('=')?.takeIf { it.isNotEmpty() }
        val agent = agentNamed(thread.agent, claude ?: "claude") ?: throw SpawnError("unknown agent ${thread.agent}")
        val setting = environment.firstOrNull { it.startsWith("KMPCLI_RULES=") }?.substringAfter('=')
        val rules = threadRules(setting, buildFilesAround(thread.cwd), ciFilesAround(thread.cwd))
        val session = agent.session(SessionSpec(thread.mode, thread.model, thread.agentSessionId, thread.cwd, instructions = rules))
        conversation = session.conversation
        process = AgentProcess(session.command.first(), session.command.drop(1), thread.cwd, environment).also { guard?.watch(it.pid) }
        restartWhenIdle = false
        apply(conversation.open())
    }

    private fun closeProcess() {
        process?.let {
            it.close()
            guard?.forget(it.pid)
        }
        process = null
    }

    /** The agent exited, or is made to. Ends the running turn, if any. */
    private fun agentGone() {
        closeProcess()
        if (phase == Phase.Running) apply(conversation.onExit())
    }

    private fun apply(step: Step) {
        // An agent that is gone reports that itself, by its closed output. One that is there
        // but has stopped reading is ended, and then reports it the same way.
        if (step.send.any { process?.writeLine(it.toString()) == false }) process?.kill()
        step.events.forEach(::emit)
        conversation.sessionId?.takeIf { it != thread.agentSessionId }?.let {
            thread = thread.copy(agentSessionId = it)
            store.save(thread)
        }
        if (phase == Phase.Running && !conversation.turnActive) finishTurn()
    }

    private fun emit(event: ThreadEvent) {
        if (!event.isEphemeral) store.append(thread.id, event)
        when (event) {
            is ThreadEvent.ApprovalRequested -> {
                openApprovals += event.approvalId
                tellUser(Attention.NeedsApproval)
            }
            is ThreadEvent.ApprovalResolved -> openApprovals -= event.approvalId
            is ThreadEvent.TurnCompleted -> lastStatus = event.status
            else -> {}
        }
        // Outside a turn there is nothing a terminal is waiting for; the log has it.
        if (phase == Phase.Idle) return
        replay.add(event)
        for (client in clients) client.send(Reply.Event(event, echo = event is ThreadEvent.UserMessage && client !== author))
    }

    /** The agent's part is over and already on screen; what the turn changed is worked out after. */
    private fun finishTurn() {
        phase = Phase.Settling
        deadline = null
        tiedTo = null
        openApprovals.clear()
        val start = before
        before = null
        if (start == null || !checkpoint(since = start)) settle(null)
    }

    private fun settle(changes: ThreadEvent?) {
        if (changes is ThreadEvent.Changes) emit(changes)
        phase = Phase.Idle
        replay.clear()
        author = null
        clients.forEach { it.send(Reply.Settled(lastStatus)) }
        when (lastStatus) {
            TurnStatus.Completed -> tellUser(Attention.Finished)
            TurnStatus.Failed -> tellUser(Attention.Failed)
            // Someone stopped it, and knows.
            TurnStatus.Interrupted -> {}
        }
        // A process whose turn failed may not be usable; the next turn resumes in a new one.
        if (lastStatus == TurnStatus.Failed || restartWhenIdle || clients.isEmpty()) closeProcess()
    }

    /** Tells the user about the thread, if no terminal is showing it. */
    private fun tellUser(attention: Attention) {
        if (clients.isNotEmpty()) return
        val setting = environment.firstOrNull { it.startsWith("$NOTIFY_VARIABLE=") }?.substringAfter('=')
        notifyCommand(setting, thread, attention)?.let { startNotifier(it, environment) }
    }
}

private const val PROJECT_LEVELS = 6

private val SETTINGS_FILES = listOf("settings.gradle.kts", "settings.gradle")

/** How many modules below a directory have their build files read: enough for an app, and a bound on a huge build. */
private const val MODULES_READ = 80

private val MODULE_BUILD_FILES = listOf("build.gradle.kts", "build.gradle")

/**
 * The build files of [directory] and of the directories above it, where the root of a build
 * says what its modules are built with. The directory with the settings file is that root:
 * a build file above it belongs to something else, and says nothing about this project.
 * The modules below [directory] that the settings file includes are read too: a thread at the
 * root may change any of them, and a target or a plugin is often named only in a module.
 */
internal fun buildFilesAround(directory: String): List<String> {
    val levels = levelsOfBuild(directory)
    val root = levels.last()
    val modules = SETTINGS_FILES
        .mapNotNull { readText("$root/$it") }
        .flatMap(::includedModules)
        .map { "$root/$it" }
        .filter { it.startsWith("$directory/") }
        .take(MODULES_READ)
    return levels.flatMap { level -> BUILD_FILES.mapNotNull { file -> readText("$level/$file") } } +
        conventionSources(root) +
        modules.flatMap { module -> MODULE_BUILD_FILES.mapNotNull { file -> readText("$module/$file") } }
}

/** How many source files of convention plugins are read, and how far below their source directory a package may be. */
private const val CONVENTION_FILES_READ = 60
private const val PACKAGE_DEPTH = 5

private fun conventionSources(root: String): List<String> = CONVENTION_SOURCES
    .flatMap { kotlinFilesBelow("$root/$it", PACKAGE_DEPTH) }
    .take(CONVENTION_FILES_READ)
    .mapNotNull(::readText)

private fun kotlinFilesBelow(directory: String, depth: Int): List<String> = fileNames(directory).flatMap { name ->
    when {
        name.endsWith(".kt") || name.endsWith(".kts") -> listOf("$directory/$name")
        depth > 0 && '.' !in name -> kotlinFilesBelow("$directory/$name", depth - 1)
        else -> emptyList()
    }
}

/** [directory] and the directories above it, up to the root of the build it is in. */
private fun levelsOfBuild(directory: String): List<String> {
    val levels = generateSequence(directory) { it.substringBeforeLast('/').takeIf(String::isNotEmpty) }.take(PROJECT_LEVELS).toList()
    val root = levels.indexOfFirst { level -> SETTINGS_FILES.any { readText("$level/$it") != null } }
    return if (root < 0) levels else levels.take(root + 1)
}

private const val WORKFLOWS = ".github/workflows"

/** Where the CI systems that keep their configuration in one file have it. */
private val OTHER_CI_FILES = listOf(".circleci/config.yml", ".gitlab-ci.yml", "bitrise.yml")

/**
 * The workflows of the project that [directory] is in: what its CI runs is what a change has to pass. They
 * are at the root of the repository, which may be above the root of the build.
 */
internal fun ciFilesAround(directory: String): List<String> {
    val levels = generateSequence(directory) { it.substringBeforeLast('/').takeIf(String::isNotEmpty) }.take(PROJECT_LEVELS).toList()
    val repository = levels.firstOrNull { ".git" in fileNames(it) }
    val searched = if (repository != null) listOf(repository) else levelsOfBuild(directory)
    return searched.flatMap { level ->
        val workflows = fileNames("$level/$WORKFLOWS").filter { it.endsWith(".yml") || it.endsWith(".yaml") }.map { "$WORKFLOWS/$it" }
        (workflows + OTHER_CI_FILES).mapNotNull { readText("$level/$it") }
    }
}
