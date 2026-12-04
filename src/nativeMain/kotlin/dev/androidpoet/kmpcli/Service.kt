@file:OptIn(ExperimentalForeignApi::class)

package dev.androidpoet.kmpcli

import dev.androidpoet.kmpcli.cli.GUARD_COMMAND
import dev.androidpoet.kmpcli.model.ThreadJson
import dev.androidpoet.kmpcli.service.Reply
import dev.androidpoet.kmpcli.service.Request
import dev.androidpoet.kmpcli.service.ThreadState
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import platform.posix.EAGAIN
import platform.posix.EINTR
import platform.posix.MSG_DONTWAIT
import platform.posix.SIGTERM
import platform.posix.WNOHANG
import platform.posix.close
import platform.posix.errno
import platform.posix.fprintf
import platform.posix.freopen
import platform.posix.kill
import platform.posix.send
import platform.posix.setsid
import platform.posix.stderr
import platform.posix.unlink
import platform.posix.waitpid

/** How long the service stays when nothing is open or running, for the next command to find it. */
private const val LINGER_MILLIS = 3_000

/** How often a thread that is waiting for its agent to stop is looked at again. */
private const val DEADLINE_CHECK_MILLIS = 200

/** A terminal that falls this far behind is cut off, so it cannot hold up the others. */
private const val OUTBOX_LIMIT = 16 * 1024 * 1024

internal fun socketPath(home: String) = "$home/service.sock"

internal fun serviceLog(home: String) = "$home/service.log"

/** One terminal's connection to the service. */
internal class Connection(val fd: Int) {
    private val reader = LineReader(fd)
    private var outbox = ByteArray(0)

    /** The thread it follows, once it has attached to one. */
    var run: ThreadRun? = null

    /** Gone, or dropped; the service closes it at the end of the round. */
    var closed = false
        private set

    val hasOutput: Boolean get() = outbox.isNotEmpty()

    fun receive(): List<String>? = reader.receive()

    /** Never waits: what the terminal has no room for is kept until it does. */
    fun send(reply: Reply) {
        if (closed) return
        outbox += (ThreadJson.encodeToString(reply) + "\n").encodeToByteArray()
        flush()
    }

    fun flush() {
        while (outbox.isNotEmpty() && !closed) {
            val count = outbox.usePinned { send(fd, it.addressOf(0), outbox.size.convert(), MSG_DONTWAIT) }.toInt()
            when {
                count > 0 -> outbox = outbox.copyOfRange(count, outbox.size)
                errno == EINTR -> {}
                errno == EAGAIN -> break
                else -> closed = true
            }
        }
        if (outbox.size > OUTBOX_LIMIT) closed = true
    }

    fun drop() {
        closed = true
    }
}

/**
 * The background service: every agent process and every thread log is its, and terminals come
 * and go. One loop waits for whichever terminal, agent or checkpoint has something next, so a
 * thread never waits for another.
 */
internal class Service(private val store: Store, private val self: String) {
    private val guard = Guard.start(self)
    private val runs = LinkedHashMap<String, ThreadRun>()
    private val connections = ArrayList<Connection>()
    private var shuttingDown = false

    fun serve(listener: Int) {
        while (!leaveRequested() && !shuttingDown) {
            val busy = connections.isNotEmpty() || runs.isNotEmpty()
            val ready =
                waitFor(
                    reading = listOf(listener) + connections.map { it.fd } + runs.values.flatMap { it.descriptors },
                    writing = connections.filter { it.hasOutput }.map { it.fd },
                    timeoutMillis =
                    when {
                        !busy -> LINGER_MILLIS
                        runs.values.any { it.hasDeadline } -> DEADLINE_CHECK_MILLIS
                        else -> -1
                    },
                )
            if (!busy && listener !in ready.readable) break

            // Threads first, then terminals, then new terminals: a descriptor opened in this
            // round can have the number of one closed in it, and must not be taken for ready.
            for (run in runs.values.toList()) {
                guarded("thread ${run.thread.id}", { run.stopNow() }) {
                    run.onReady(ready.readable)
                    run.onTime()
                }
            }
            for (connection in connections.toList()) {
                if (connection.fd in ready.writable) connection.flush()
                if (connection.fd in ready.readable) read(connection)
            }
            if (listener in ready.readable) acceptOn(listener)?.let { connections += Connection(it) }

            for (connection in connections.filter { it.closed }) {
                connection.run?.detach(connection)
                close(connection.fd)
                connections -= connection
            }
            runs.values.removeAll { it.finished }
            collectNotifiers()
        }
        runs.values.forEach { it.shutdown() }
        connections.forEach { close(it.fd) }
    }

    private fun read(connection: Connection) {
        val lines = connection.receive() ?: return connection.drop()
        for (line in lines) {
            val request = runCatching { ThreadJson.decodeFromString<Request>(line) }.getOrNull()
            if (request == null) {
                // Answered, so that a terminal waiting for a reply is not left waiting.
                connection.send(Reply.Refused("the background service did not understand the request"))
                continue
            }
            guarded("request", { connection.send(Reply.Refused(it.message ?: "the request failed")) }) { handle(connection, request) }
        }
    }

    private fun handle(connection: Connection, request: Request) {
        val run = connection.run
        when (request) {
            Request.Status -> connection.send(Reply.Status(VERSION, runs.values.map { ThreadState(it.thread.id, it.activity) }))
            is Request.Attach -> {
                val attached = runs.getOrPut(request.thread.id) { ThreadRun(store, request.thread, self, guard) }
                run?.detach(connection)
                connection.run = attached
                attached.attach(connection, request.thread, request.environment)
            }
            is Request.Prompt -> run?.prompt(connection, request.text, request.tied)
            Request.Interrupt -> run?.interrupt()
            Request.Stop -> run?.stopNow()
            is Request.Approval -> run?.approve(request.approvalId, request.decision)
            is Request.SetMode -> run?.setMode(request.mode)
            is Request.SetModel -> run?.setModel(request.model)
            is Request.StopThread ->
                connection.send(if (runs[request.id]?.stop() == true) Reply.Stopped else Reply.Refused("no turn is running in that thread"))
            Request.Shutdown -> shuttingDown = true
        }
    }

    /** One thread's trouble, or one terminal's, must not end the service for the others. */
    private fun guarded(what: String, recover: (Exception) -> Unit, block: () -> Unit) {
        try {
            block()
        } catch (error: Exception) {
            fprintf(stderr, "kmpcli service: %s: %s\n", what, error.message ?: error.toString())
            runCatching { recover(error) }
        }
    }
}

/**
 * A second process that stops the agents if the service ends without doing so — it was killed,
 * or it crashed. The service tells it which agents are running; when the service is gone, so
 * is the pipe between them, and the guard ends every agent it still knows of.
 */
internal class Guard private constructor(private val process: AgentProcess) {
    companion object {
        /** Null if it could not be started; the service then runs without one. */
        fun start(self: String): Guard? = try {
            Guard(AgentProcess(self, listOf(GUARD_COMMAND)))
        } catch (error: SpawnError) {
            null
        }
    }

    fun watch(pid: Int) {
        process.writeLine("+$pid")
    }

    fun forget(pid: Int) {
        process.writeLine("-$pid")
    }
}

/** The guard's side: reads `+pid` and `-pid` until the service is gone, then ends what is left. */
internal fun runGuard(): Int {
    ignoreSignals()
    val agents = LinkedHashSet<Int>()
    val service = LineReader(0)
    while (true) {
        val lines = service.receive() ?: break
        for (line in lines) {
            val pid = line.drop(1).toIntOrNull() ?: continue
            if (line.startsWith("+")) agents += pid else agents -= pid
        }
    }
    // Each agent is the leader of its own process group.
    agents.forEach { kill(-it, SIGTERM) }
    return 0
}

/** Becomes the background service for [home], unless one is already running. */
internal fun runService(store: Store): Int {
    val home = store.home
    makeDirs(home)
    // The lock is let go when the process ends, however it ends, so it never goes stale.
    if (!holdLock("$home/service.lock")) return 0
    // Out of the session of the terminal that started it, which may close at any time.
    setsid()
    installServiceSignalHandlers()
    freopen(serviceLog(home), "a", stderr)
    val path = socketPath(home)
    unlink(path)
    val listener = listenAt(path)
    Service(store, executablePath()).serve(listener)
    unlink(path)
    return 0
}

private val notifiers = ArrayList<Int>()

/** Starts a command that tells the user something. Nothing waits for it, and its failure is nobody's trouble. */
internal fun startNotifier(command: List<String>, environment: List<String>) {
    try {
        notifiers += spawnProcess(command.first(), command.drop(1), devNull = listOf(0, 1, 2), ownGroup = true, environment = environment)
    } catch (error: SpawnError) {
        fprintf(stderr, "kmpcli service: %s\n", error.message)
    }
}

/** Collects the notifiers that have ended, so that they do not stay behind as dead processes. */
private fun collectNotifiers() {
    notifiers.removeAll { memScoped { waitpid(it, alloc<IntVar>().ptr, WNOHANG) } != 0 }
}
