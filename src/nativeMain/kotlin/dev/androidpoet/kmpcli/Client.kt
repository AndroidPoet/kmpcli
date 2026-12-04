@file:OptIn(ExperimentalForeignApi::class)

package dev.androidpoet.kmpcli

import dev.androidpoet.kmpcli.cli.SERVICE_COMMAND
import dev.androidpoet.kmpcli.model.ApprovalDecision
import dev.androidpoet.kmpcli.model.PermissionMode
import dev.androidpoet.kmpcli.model.ThreadEvent
import dev.androidpoet.kmpcli.model.ThreadInfo
import dev.androidpoet.kmpcli.model.ThreadJson
import dev.androidpoet.kmpcli.model.TurnStatus
import dev.androidpoet.kmpcli.service.Reply
import dev.androidpoet.kmpcli.service.Request
import dev.androidpoet.kmpcli.terminal.Style
import dev.androidpoet.kmpcli.terminal.Transcript
import kotlinx.cinterop.ExperimentalForeignApi
import platform.posix.SIGPIPE
import platform.posix.SIG_IGN
import platform.posix.close
import platform.posix.fprintf
import platform.posix.signal
import platform.posix.stderr
import platform.posix.usleep

private const val START_ATTEMPTS = 250
private const val START_PAUSE_MICROS = 20_000u

/**
 * How long a wait for the user or the service lasts before signals are looked at again: one
 * that arrives just before the wait began does not end it.
 */
private const val SIGNAL_CHECK_MILLIS = 250

/** The user left the terminal's side of a thread; the thread itself goes on. */
internal class Detached : Exception()

/** This process's connection to the background service. */
internal class Link(val fd: Int) {
    private val reader = LineReader(fd)
    private val unread = ArrayDeque<Reply>()

    init {
        // A service that is gone must fail a write, not end this process.
        signal(SIGPIPE, SIG_IGN)
    }

    val hasUnread: Boolean get() = unread.isNotEmpty()

    fun send(request: Request) {
        // A failed write means the service is gone; the next read reports it.
        writeLine(fd, ThreadJson.encodeToString(request))
    }

    /** Reads once from the service. Brings nothing if a signal arrived first. */
    fun fill() {
        val lines = reader.receive() ?: throw UserError("the kmpcli background service stopped; threads are saved, see `kmpcli ls`")
        lines.mapNotNullTo(unread) { runCatching { ThreadJson.decodeFromString<Reply>(it) }.getOrNull() }
    }

    /** Reads what has already arrived, without waiting for more. */
    fun fillAvailable() {
        while (fd in waitFor(listOf(fd), timeoutMillis = 0).readable) fill()
    }

    /** The next reply, or null if a signal arrived before one did. */
    fun next(): Reply? {
        if (unread.isEmpty()) fill()
        return unread.removeFirstOrNull()
    }

    fun anyUnread(matches: (Reply) -> Boolean): Boolean = unread.any(matches)

    /** Null if the service went away instead of answering. */
    fun status(): Reply.Status? {
        send(Request.Status)
        return try {
            var reply = next()
            while (reply !is Reply.Status) reply = next()
            reply
        } catch (gone: UserError) {
            null
        }
    }

    fun close() {
        close(fd)
    }
}

/** Connects to the service of [home] if one is running. */
internal fun connectService(home: String): Link? = connectTo(socketPath(home))?.let(::Link)

/** Connects to the service of [home], starting it if there is none or it is an older kmpcli. */
internal fun startService(home: String): Link {
    makeDirs(home)
    repeat(START_ATTEMPTS) { attempt ->
        val link = connectService(home)
        val status = link?.status()
        when {
            link == null -> {}
            status == null -> link.close()
            status.version == VERSION -> return link
            status.threads.isNotEmpty() ->
                throw UserError(
                    "kmpcli ${status.version} is running in the background with threads open, and this is kmpcli $VERSION; " +
                        "close them, or stop them all with `kmpcli stop --all`",
                )
            else -> {
                link.send(Request.Shutdown)
                runCatching { while (true) link.fill() }
                link.close()
            }
        }
        // One that is just exiting may still hold the lock; a later attempt starts another.
        if (attempt % 25 == 0) spawnProcess(executablePath(), listOf(SERVICE_COMMAND), devNull = listOf(0, 1, 2))
        usleep(START_PAUSE_MICROS)
    }
    throw UserError("could not start the kmpcli background service; see ${serviceLog(home)}")
}

/**
 * A terminal's side of one thread: sends what the user does to the service and prints what the
 * thread does. The thread itself lives in the service and goes on when this ends.
 */
internal class ThreadClient(
    private val link: Link,
    private val style: Style,
    /** Whether there is a person to answer permission prompts. */
    private val interactive: Boolean,
) {
    private lateinit var transcript: Transcript

    lateinit var thread: ThreadInfo
        private set

    /** A turn is running, or was when this last heard. */
    var turnActive = false
        private set

    private var interrupts = 0

    val mode: PermissionMode get() = thread.mode

    /** The service has said something that is not on screen yet. */
    val hasNews: Boolean get() = link.hasUnread

    fun attach(wanted: ThreadInfo) {
        link.send(Request.Attach(wanted, environment()))
        while (true) {
            when (val reply = link.next()) {
                is Reply.Attached -> {
                    thread = reply.thread
                    turnActive = reply.turnActive
                    transcript = Transcript(style, echoUser = false, cwd = thread.cwd)
                    return
                }
                is Reply.Refused -> throw UserError(reply.message)
                else -> {}
            }
        }
    }

    fun prompt(text: String) {
        // Without a person here, nobody would know of a turn this process left behind.
        link.send(Request.Prompt(text, tied = !interactive))
        turnActive = true
        interrupts = 0
    }

    /** Sends the prompt and returns as soon as the service has taken it. */
    fun promptAndLeave(text: String) {
        link.send(Request.Prompt(text))
        while (true) {
            when (val reply = link.next()) {
                is Reply.Refused -> throw UserError(reply.message)
                is Reply.Event, is Reply.Settled -> return
                else -> {}
            }
        }
    }

    fun setModel(model: String?) {
        link.send(Request.SetModel(model))
        thread = thread.copy(model = model)
    }

    fun setMode(mode: PermissionMode) {
        link.send(Request.SetMode(mode))
        thread = thread.copy(mode = mode)
    }

    /** Waits at the prompt until the user has typed a line (true) or the service has news. */
    fun awaitInput(): Boolean {
        while (true) {
            if (leaveRequested()) throw Detached()
            takeInterrupt()
            val ready = waitFor(listOf(0, link.fd), timeoutMillis = SIGNAL_CHECK_MILLIS).readable
            if (0 in ready) return true
            if (link.fd in ready) {
                link.fill()
                if (link.hasUnread) return false
            }
        }
    }

    /** Shows the running turn until it has settled. */
    fun follow(): TurnStatus {
        while (true) {
            signals()
            if (!link.hasUnread && link.fd !in waitFor(listOf(link.fd), timeoutMillis = SIGNAL_CHECK_MILLIS).readable) continue
            when (val reply = link.next()) {
                is Reply.Event -> show(reply)
                is Reply.Settled -> {
                    out(transcript.gap())
                    turnActive = false
                    return reply.status
                }
                is Reply.Refused -> {
                    fprintf(stderr, "kmpcli: %s\n", reply.message)
                    turnActive = false
                    return TurnStatus.Failed
                }
                else -> {}
            }
        }
    }

    private fun signals() {
        if (leaveRequested()) throw Detached()
        if (takeInterrupt()) {
            interrupts += 1
            // The first Ctrl-C asks the agent to stop; a second one stops waiting for it.
            link.send(if (interrupts == 1) Request.Interrupt else Request.Stop)
        }
    }

    private fun show(reply: Reply.Event) {
        turnActive = true
        transcript.echoUser = reply.echo
        out(transcript.render(reply.event))
        if (reply.event is ThreadEvent.ApprovalRequested) answer(reply.event.approvalId)
    }

    private fun answer(approvalId: String) {
        if (!interactive) {
            link.send(Request.Approval(approvalId, ApprovalDecision.Deny))
            return
        }

        fun answered() = link.anyUnread {
            it is Reply.Event && it.event is ThreadEvent.ApprovalResolved && it.event.approvalId == approvalId
        }
        // What has already arrived may hold the answer: this terminal attached to a turn that
        // had been asked before, or another terminal was quicker.
        link.fillAvailable()
        if (answered()) return
        out("  ${style.dim("[y] allow  [a] allow for this session  [n] deny")} › ")
        while (true) {
            signals()
            val ready = waitFor(listOf(0, link.fd), timeoutMillis = SIGNAL_CHECK_MILLIS).readable
            if (link.fd in ready) {
                link.fill()
                if (answered()) return println()
            } else if (0 in ready) {
                val decision =
                    when (runCatching { readlnOrNull() }.getOrNull()?.trim()?.lowercase()) {
                        "y", "yes" -> ApprovalDecision.Allow
                        "a", "always" -> ApprovalDecision.AllowSession
                        else -> ApprovalDecision.Deny
                    }
                return link.send(Request.Approval(approvalId, decision))
            }
        }
    }
}
