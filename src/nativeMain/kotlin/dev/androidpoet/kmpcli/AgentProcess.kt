@file:OptIn(ExperimentalForeignApi::class)

package dev.androidpoet.kmpcli

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.staticCFunction
import kotlinx.cinterop.usePinned
import platform.posix.EAGAIN
import platform.posix.EINTR
import platform.posix.F_SETFL
import platform.posix.O_NONBLOCK
import platform.posix.SIGHUP
import platform.posix.SIGINT
import platform.posix.SIGKILL
import platform.posix.SIGPIPE
import platform.posix.SIGQUIT
import platform.posix.SIGTERM
import platform.posix.SIG_IGN
import platform.posix.WNOHANG
import platform.posix.close
import platform.posix.errno
import platform.posix.fcntl
import platform.posix.kill
import platform.posix.pipe
import platform.posix.siginterrupt
import platform.posix.signal
import platform.posix.usleep
import platform.posix.waitpid
import platform.posix.write
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** How long a process that was told to end has before it is killed. */
private val CLOSE_GRACE = 1.seconds

private const val CLOSE_POLL_MICROS = 10_000u

/** How long a process may leave what is written to it unread. */
private val WRITE_PATIENCE = 2.seconds

private const val WRITE_POLL_MILLIS = 100

@Volatile
private var interruptRequested = false

@Volatile
private var leaveRequested = false

/**
 * For a terminal following a thread. Ctrl-C sets a flag instead of ending kmpcli, and breaks a
 * blocking read so the flag is seen at once. Ctrl-\, being told to quit and a closed terminal
 * set another: kmpcli then leaves, and the thread goes on in the background service. A service
 * that is gone must fail a write, not kill kmpcli with SIGPIPE.
 */
internal fun installSignalHandlers() {
    signal(SIGINT, staticCFunction<Int, Unit> { interruptRequested = true })
    siginterrupt(SIGINT, 1)
    for (leave in listOf(SIGTERM, SIGHUP, SIGQUIT)) {
        signal(leave, staticCFunction<Int, Unit> { leaveRequested = true })
        siginterrupt(leave, 1)
    }
    signal(SIGPIPE, SIG_IGN)
}

/**
 * For the background service, which outlives the terminal that started it: only being told to
 * quit ends it, and it then stops its agents first.
 */
internal fun installServiceSignalHandlers() {
    signal(SIGTERM, staticCFunction<Int, Unit> { leaveRequested = true })
    siginterrupt(SIGTERM, 1)
    for (ignored in listOf(SIGHUP, SIGINT, SIGQUIT, SIGPIPE)) signal(ignored, SIG_IGN)
}

/** For the guard, which must outlive everything that can end the service. */
internal fun ignoreSignals() {
    for (ignored in listOf(SIGTERM, SIGHUP, SIGINT, SIGQUIT, SIGPIPE)) signal(ignored, SIG_IGN)
}

internal fun leaveRequested(): Boolean = leaveRequested

/** True once per Ctrl-C. */
internal fun takeInterrupt(): Boolean = interruptRequested.also { interruptRequested = false }

/**
 * A child process speaking newline-delimited JSON on its stdin and stdout. It runs in its own
 * process group, so a terminal's Ctrl-C never reaches it; it is asked to stop in its own
 * protocol instead.
 */
internal class AgentProcess(
    program: String,
    args: List<String>,
    /** Where it starts, or else in the current directory. */
    directory: String? = null,
    /** As `NAME=value`, or else this process's environment. */
    environment: List<String>? = null,
) {
    /** Also the id of its process group. */
    val pid: Int
    private val toChild: Int

    /** What the process prints; readable when [receive] has something to return. */
    val output: Int
    private val reader: LineReader
    private var exited = false

    init {
        memScoped {
            val stdin = allocArray<IntVar>(2)
            val stdout = allocArray<IntVar>(2)
            if (pipe(stdin) != 0 || pipe(stdout) != 0) throw SpawnError("could not create a pipe: ${lastError()}")
            // Our ends must not leak into the agents started after this one.
            closeOnExec(stdin[1])
            closeOnExec(stdout[0])

            pid =
                try {
                    spawnProcess(
                        program,
                        args,
                        files = mapOf(0 to stdin[0], 1 to stdout[1]),
                        devNull = listOf(2),
                        closing = listOf(stdin[0], stdin[1], stdout[0], stdout[1]),
                        ownGroup = true,
                        directory = directory,
                        environment = environment,
                    )
                } catch (error: SpawnError) {
                    close(stdin[1])
                    close(stdout[0])
                    throw error
                } finally {
                    close(stdin[0])
                    close(stdout[1])
                }
            toChild = stdin[1]
            // A write must come back when the process is not reading, rather than wait for it.
            fcntl(toChild, F_SETFL, O_NONBLOCK)
            output = stdout[0]
        }
        reader = LineReader(output)
    }

    fun isAlive(): Boolean = !reaped(WNOHANG)

    /**
     * False if the process is gone, or has not read for [WRITE_PATIENCE]: the caller serves
     * other threads too and cannot wait for one agent.
     */
    fun writeLine(line: String): Boolean {
        val bytes = (line + "\n").encodeToByteArray()
        val patience = TimeSource.Monotonic.markNow() + WRITE_PATIENCE
        var offset = 0
        while (offset < bytes.size) {
            val count = bytes.usePinned { write(toChild, it.addressOf(offset), (bytes.size - offset).convert()) }
            when {
                count > 0 -> offset += count.toInt()
                errno == EINTR -> {}
                errno != EAGAIN || patience.hasPassedNow() -> return false
                else -> waitFor(reading = emptyList(), writing = listOf(toChild), timeoutMillis = WRITE_POLL_MILLIS)
            }
        }
        return true
    }

    /** Ends the process and everything it started, at once. [close] is still owed. */
    fun kill() {
        if (!reaped(WNOHANG)) kill(-pid, SIGKILL)
    }

    /** The lines one read brought, or null once the process has closed its output. */
    fun receive(): List<String>? = reader.receive()

    /** Ends the process. One that does not end when asked is killed, so this never waits long. */
    fun close() {
        close(toChild)
        close(output)
        if (reaped(WNOHANG)) return
        // The whole group: an agent started through a launcher such as npx is a child of the
        // process kmpcli started, and would otherwise be left running.
        kill(-pid, SIGTERM)
        val patience = TimeSource.Monotonic.markNow() + CLOSE_GRACE
        while (!reaped(WNOHANG)) {
            if (patience.hasPassedNow()) {
                kill(-pid, SIGKILL)
                reaped(0)
                break
            }
            usleep(CLOSE_POLL_MICROS)
        }
    }

    /**
     * Whether the process has exited, collecting it if so. Asked only once after that: the
     * process id may by then belong to something else.
     */
    private fun reaped(options: Int): Boolean {
        while (!exited) {
            val collected = memScoped { waitpid(pid, alloc<IntVar>().ptr, options) }
            when {
                collected == 0 -> return false
                collected < 0 && errno == EINTR -> {}
                else -> exited = true
            }
        }
        return true
    }
}
