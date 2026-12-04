@file:OptIn(ExperimentalForeignApi::class)

package dev.androidpoet.kmpcli

import dev.androidpoet.kmpcli.agent.AGENT_NAMES
import dev.androidpoet.kmpcli.agent.DEFAULT_AGENT
import dev.androidpoet.kmpcli.agent.agentNamed
import dev.androidpoet.kmpcli.cli.COMPOSE_RULES
import dev.androidpoet.kmpcli.cli.Invocation
import dev.androidpoet.kmpcli.cli.KMP_RULES
import dev.androidpoet.kmpcli.cli.SKILL
import dev.androidpoet.kmpcli.cli.Target
import dev.androidpoet.kmpcli.cli.USAGE
import dev.androidpoet.kmpcli.cli.isContinued
import dev.androidpoet.kmpcli.cli.isSlashCommand
import dev.androidpoet.kmpcli.cli.joinPromptLines
import dev.androidpoet.kmpcli.cli.listingJson
import dev.androidpoet.kmpcli.cli.parseInvocation
import dev.androidpoet.kmpcli.model.PermissionMode
import dev.androidpoet.kmpcli.model.ThreadEvent
import dev.androidpoet.kmpcli.model.ThreadInfo
import dev.androidpoet.kmpcli.model.ThreadJson
import dev.androidpoet.kmpcli.model.ThreadMatch
import dev.androidpoet.kmpcli.model.TurnStatus
import dev.androidpoet.kmpcli.model.age
import dev.androidpoet.kmpcli.model.latestIn
import dev.androidpoet.kmpcli.model.matching
import dev.androidpoet.kmpcli.model.project
import dev.androidpoet.kmpcli.service.Activity
import dev.androidpoet.kmpcli.service.Reply
import dev.androidpoet.kmpcli.service.Request
import dev.androidpoet.kmpcli.terminal.Style
import dev.androidpoet.kmpcli.terminal.Transcript
import kotlinx.cinterop.ExperimentalForeignApi
import platform.posix.F_OK
import platform.posix.access
import platform.posix.chdir
import platform.posix.fprintf
import platform.posix.stderr
import kotlin.random.Random
import kotlin.system.exitProcess

internal const val VERSION = "0.7.10"

/** Lines that arrive this soon after one another were pasted together, not typed. */
private const val PASTE_WAIT_MILLIS = 30

/** A problem to report to the user in one line, not a bug. */
internal class UserError(message: String) : Exception(message)

fun main(args: Array<String>) {
    val code =
        try {
            run(parseInvocation(args.toList()))
        } catch (error: Exception) {
            if (error !is UserError && error !is FileError && error !is SpawnError) throw error
            fprintf(stderr, "kmpcli: %s\n", error.message)
            1
        }
    exitProcess(code)
}

private fun run(invocation: Invocation): Int {
    val home = env("KMPCLI_HOME") ?: "${env("HOME") ?: throw UserError("HOME is not set")}/.kmpcli"
    // Absolute, because the background service does not stay in the directory it was started in.
    val store = Store(if (home.startsWith("/")) home else "${currentDir()}/$home")
    val style = Style(enabled = isTerminal(1) && env("NO_COLOR") == null)
    when (invocation) {
        Invocation.Help -> println(USAGE)
        Invocation.Skill -> println(SKILL)
        Invocation.Rules -> println(KMP_RULES + "\n\n" + COMPOSE_RULES)
        Invocation.Version -> println("kmpcli $VERSION")
        is Invocation.Invalid -> {
            fprintf(stderr, "kmpcli: %s\nTry `kmpcli --help`.\n", invocation.message)
            return 2
        }
        is Invocation.ListThreads -> list(store, style, invocation.all, invocation.json)
        is Invocation.Show -> {
            val thread = store.pick(invocation.id)
            val transcript = Transcript(style, echoUser = true, cwd = thread.cwd)
            store.events(thread.id).forEach { out(transcript.render(it)) }
        }
        is Invocation.Remove -> remove(store, store.find(invocation.id), invocation.force)
        is Invocation.Stop -> stop(store, invocation.id)
        Invocation.Service -> return runService(store)
        Invocation.Guard -> return runGuard()
        is Invocation.Checkpoint -> checkpoint(invocation.threadId, invocation.since)
        is Invocation.Diff -> return showDiff(store, store.pick(invocation.id), invocation.turn)
        is Invocation.Undo -> undo(store, store.pick(invocation.id), invocation.turn)
        is Invocation.Commit -> return commit(store.pick(invocation.id), invocation.message, agentProgram())
        is Invocation.PullRequest -> {
            val thread = store.pick(invocation.id)
            // gh works on the repository of the current directory.
            if (chdir(thread.cwd) != 0) throw UserError("${thread.cwd} is not reachable: ${lastError()}")
            return pullRequest(thread, agentProgram())
        }
        is Invocation.Chat -> return chat(store, style, invocation)
    }
    return 0
}

private fun agentProgram(): String = env("KMPCLI_AGENT") ?: "claude"

/** What the background service is doing with each thread it has; nothing if it is not running. */
internal fun Store.activities(): Map<String, Activity> {
    val link = connectService(home) ?: return emptyMap()
    try {
        return link.status()?.threads.orEmpty().associate { it.id to it.activity }
    } finally {
        link.close()
    }
}

private fun stop(store: Store, id: String?) {
    val link = connectService(store.home) ?: throw UserError("nothing is running")
    try {
        if (id == null) {
            link.send(Request.Shutdown)
            // The service closes the connection when it has stopped its agents.
            runCatching { while (true) link.fill() }
            println("stopped every thread and the background service")
            return
        }
        val thread = store.find(id)
        link.send(Request.StopThread(thread.id))
        var reply = link.next()
        while (reply !is Reply.Stopped && reply !is Reply.Refused) reply = link.next()
        if (reply is Reply.Refused) throw UserError("${thread.id} is not running a turn")
        println("stopped ${thread.id}  ${thread.title}")
    } finally {
        link.close()
    }
}

/** The work of `internal-checkpoint`, which the service runs as a process of its own. */
private fun checkpoint(threadId: String, since: String?) {
    val git = Git.at(currentDir()) ?: return
    val now = git.checkpoint(threadId) ?: return
    if (since == null) {
        println(now)
    } else {
        val stat = git.stat(since, now) ?: return
        println(ThreadJson.encodeToString<ThreadEvent>(ThreadEvent.Changes(since, now, stat.files, stat.insertions, stat.deletions)))
    }
}

private fun remove(store: Store, thread: ThreadInfo, force: Boolean) {
    if (thread.id in store.activities()) {
        throw UserError(
            "${thread.id} is open in a terminal or running; close it, or stop it with `kmpcli stop ${thread.id}`, and try again",
        )
    }
    val origin = thread.worktreeOf
    if (origin != null) {
        val removed = Git.at(origin)?.removeWorktree(store.worktree(thread.id), force)
        if (removed?.ok == false && !force) {
            throw UserError(
                "the worktree was not removed (${removed.output.trim()}); commit its changes or use `kmpcli rm ${thread.id} --force`",
            )
        }
    }
    Git.at(origin ?: thread.cwd)?.forgetAll(thread.id)
    store.delete(thread.id)
    println("deleted ${thread.id}  ${thread.title}")
}

/** A new thread that works in its own worktree, on its own branch, of the repository here. */
private fun worktreeThread(store: Store, now: Long): ThreadInfo {
    val here = currentDir()
    val git = Git.at(here) ?: throw UserError("--worktree needs a git repository, and $here is not in one")
    val id = newId()
    val path = store.worktree(id)
    makeDirs("${store.home}/worktrees")
    val added = git.addWorktree(path, "kmpcli/$id")
    if (!added.ok) throw UserError("could not create the worktree: ${added.output.trim()}")
    // Started in a subdirectory of the repository, the thread works in the same subdirectory.
    return ThreadInfo(id = id, cwd = path + here.removePrefix(git.root), worktreeOf = here, createdAt = now, updatedAt = now)
}

private fun Store.worktree(threadId: String) = "$home/worktrees/$threadId"

private fun list(store: Store, style: Style, all: Boolean, json: Boolean) {
    val cwd = currentDir()
    val threads = store.threads().filter { all || it.project == cwd }.sortedByDescending { it.updatedAt }
    if (json) {
        println(listingJson(threads, store.activities()))
        return
    }
    if (threads.isEmpty()) {
        println(if (all) "no threads yet" else "no threads in this directory (try `kmpcli ls --all`)")
        return
    }
    val now = nowMillis()
    val activities = store.activities()
    for (thread in threads) {
        val where = if (all) "  " + style.dim(thread.project) else ""
        val doing = activities[thread.id]?.let { "  " + style.yellow("[${it.label}]") }.orEmpty()
        println("${style.cyan(thread.id)}  ${age(thread.updatedAt, now).padStart(4)}  ${thread.title}$doing$where")
    }
}

private fun chat(store: Store, style: Style, invocation: Invocation.Chat): Int {
    val now = nowMillis()
    val existing =
        when (val target = invocation.target) {
            Target.New -> null
            Target.Latest -> store.latestHere()
            is Target.Thread -> store.find(target.id)
        }
    // Checked before a worktree is made for a thread that could not run.
    val agentName = invocation.agent ?: existing?.agent ?: DEFAULT_AGENT
    val agent = agentNamed(agentName, agentProgram()) ?: throw UserError("unknown agent $agentName; there are $AGENT_NAMES")
    val interactive = isTerminal(0)
    val prompt = invocation.prompt ?: if (interactive) null else generateSequence(::readlnOrNull).joinToString("\n").trim().ifEmpty { null }
    if (invocation.detach && prompt == null) throw UserError("--detach needs a prompt")
    if (prompt == null && !interactive && existing == null) throw UserError("no prompt given")
    val base =
        existing
            ?: if (invocation.worktree) worktreeThread(store, now) else ThreadInfo(newId(), currentDir(), createdAt = now, updatedAt = now)
    val thread = base.copy(mode = invocation.mode ?: base.mode, model = invocation.model ?: base.model, agent = agentName)
    if (thread.model != null && !agent.takesModel) throw UserError("--model is not supported with ${agent.name}")
    // The agent works in the thread's directory, wherever the thread is resumed from.
    if (chdir(thread.cwd) != 0) throw UserError("the thread's directory ${thread.cwd} is not reachable: ${lastError()}")

    installSignalHandlers()
    val link = startService(store.home)
    try {
        val client = ThreadClient(link, style, interactive)
        client.attach(thread)
        val id = client.thread.id
        if (prompt != null && client.turnActive) {
            throw UserError("$id is running a turn; watch it with `kmpcli -r $id` or stop it with `kmpcli stop $id`")
        }
        // Without a prompt and without a person, all there is to do is watch a running turn end.
        if (prompt == null && !interactive && !client.turnActive) throw UserError("no prompt given")
        if (invocation.detach) {
            client.promptAndLeave(prompt!!)
            println("$id is running in the background; `kmpcli -r $id` shows it")
            return 0
        }
        if (interactive) println(style.dim("thread $id · ${client.thread.agent} · ${client.mode.flag} · ${client.thread.cwd}"))
        return converse(store, client, style, interactive, prompt)
    } finally {
        link.close()
    }
}

/** Runs prompts until the user is done; without a person, the one prompt. Returns the exit code. */
private fun converse(store: Store, client: ThreadClient, style: Style, interactive: Boolean, first: String?): Int {
    var prompt = first
    var status = TurnStatus.Completed
    try {
        while (true) {
            // Also when another terminal has started a turn in this thread.
            if (client.turnActive || client.hasNews) {
                status = client.follow()
                if (!interactive) break
                continue
            }
            val text = prompt ?: readPrompt(store, client, style) ?: break
            prompt = null
            if (text.isNotEmpty()) client.prompt(text)
        }
    } catch (left: Detached) {
        val id = client.thread.id
        if (client.turnActive) println("\n" + style.dim("left $id running; `kmpcli -r $id` shows it, `kmpcli stop $id` stops it"))
        return if (interactive) 0 else 1
    }
    return if (interactive || status == TurnStatus.Completed) 0 else 1
}

/** The commands that take nothing after them. */
private val BARE_COMMANDS = setOf("/quit", "/exit", "/help", "/diff", "/undo")

private val MODE_FLAGS = PermissionMode.entries.joinToString { it.flag }

private val PROMPT_HELP = """/mode <mode>    one of $MODE_FLAGS; without a mode, shows the current one
/model <name>   the model for the next turns; without a name, shows the current one
/diff           what the thread changed
/undo           put the files back as they were before the last turn
/quit           leave; Ctrl-D does the same
Anything else is a prompt for the agent. A line ending with \ goes on in the next."""

/**
 * Reads the next prompt, handling the slash commands itself. Null means the user is done, and
 * an empty line that the background service has something to show first.
 */
private fun readPrompt(store: Store, client: ThreadClient, style: Style): String? {
    while (true) {
        out(style.bold("› "))
        if (!client.awaitInput()) {
            println()
            return ""
        }
        val typed = runCatching { readlnOrNull() }.getOrNull()
        if (typed == null) {
            println()
            return null
        }
        val line = joinPromptLines(readRest(typed, style))
        val words = line.split(' ').filter { it.isNotEmpty() }
        when {
            line.isEmpty() -> {}
            line == "/quit" || line == "/exit" -> return null
            line == "/help" -> println(PROMPT_HELP)
            // Pasted with more lines after it: neither run as a command nor shown to the agent.
            '\n' in line && isCommandLine(line.substringBefore('\n')) ->
                println("a command takes one line, and ${line.lines().size} came together; nothing was sent")
            // `/diff 2` is a slip, not another command: say so instead of calling /diff unknown.
            words.first() in BARE_COMMANDS && words.size > 1 -> println("${words.first()} takes nothing after it")
            words.first() == "/mode" -> {
                val wanted = words.getOrNull(1)
                val mode = wanted?.let(PermissionMode::fromFlag)
                when {
                    wanted == null -> println("mode is ${client.mode.flag}; choose one of: $MODE_FLAGS")
                    mode == null -> println("$wanted is not a mode; choose one of: $MODE_FLAGS")
                    else -> {
                        client.setMode(mode)
                        println(style.dim("mode ${mode.flag}"))
                    }
                }
            }
            words.first() == "/model" -> {
                val model = words.getOrNull(1)
                val agent = agentNamed(client.thread.agent, agentProgram())
                when {
                    model == null -> println("model is ${client.thread.model ?: "the agent's default"}; `/model <name>` changes it")
                    agent?.takesModel != true -> println("${client.thread.agent} does not take a model from kmpcli")
                    else -> {
                        client.setModel(model)
                        println(style.dim("model $model, from the next turn on"))
                    }
                }
            }
            line == "/diff" || line == "/undo" ->
                try {
                    if (line == "/diff") showDiff(store, client.thread, turn = null) else undo(store, client.thread, turn = null)
                } catch (error: UserError) {
                    println(error.message)
                }
            isCommandLine(line) -> println("unknown command ${words.first()}; /help lists them")
            else -> return line
        }
    }
}

/**
 * Whether a typed line is for kmpcli itself. `/tmp is full` is not: its first word is a path
 * that exists, so it is a prompt.
 */
private fun isCommandLine(line: String): Boolean = isSlashCommand(line) && access(line.trim().substringBefore(' '), F_OK) != 0

/**
 * The lines of one prompt, given its first: the lines that follow one ending with a backslash,
 * and the lines that are already there, as after pasting several at once.
 */
private fun readRest(first: String, style: Style): List<String> {
    val lines = mutableListOf(first)
    while (true) {
        val continued = isContinued(lines.last())
        if (continued) out(style.dim("… "))
        if (!continued && 0 !in waitFor(listOf(0), timeoutMillis = PASTE_WAIT_MILLIS).readable) break
        lines += runCatching { readlnOrNull() }.getOrNull() ?: break
    }
    return lines
}

private fun Store.find(idPrefix: String): ThreadInfo = when (val match = threads().matching(idPrefix)) {
    is ThreadMatch.Found -> match.thread
    ThreadMatch.None -> throw UserError("no thread with id $idPrefix (see `kmpcli ls --all`)")
    is ThreadMatch.Ambiguous -> throw UserError("$idPrefix matches ${match.ids.joinToString()}; give more of the id")
}

/** The thread with this id, or the latest of this directory when no id is given. */
private fun Store.pick(idPrefix: String?): ThreadInfo = idPrefix?.let { find(it) } ?: latestHere()

private fun Store.latestHere(): ThreadInfo = threads().latestIn(currentDir()) ?: throw UserError("no threads in this directory yet")

private fun newId(): String = Random.nextInt().toUInt().toString(16).padStart(8, '0')
