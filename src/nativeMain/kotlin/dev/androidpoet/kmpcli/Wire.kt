@file:OptIn(ExperimentalForeignApi::class)

package dev.androidpoet.kmpcli

import dev.androidpoet.kmpcli.spawn.kmpcli_environ
import dev.androidpoet.kmpcli.spawn.kmpcli_executable
import dev.androidpoet.kmpcli.spawn.kmpcli_unix_bind
import dev.androidpoet.kmpcli.spawn.kmpcli_unix_connect
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.posix.AF_UNIX
import platform.posix.EINTR
import platform.posix.FD_CLOEXEC
import platform.posix.F_SETFD
import platform.posix.LOCK_EX
import platform.posix.LOCK_NB
import platform.posix.O_CLOEXEC
import platform.posix.O_CREAT
import platform.posix.O_RDONLY
import platform.posix.O_RDWR
import platform.posix.PATH_MAX
import platform.posix.POLLERR
import platform.posix.POLLHUP
import platform.posix.POLLIN
import platform.posix.POLLNVAL
import platform.posix.POLLOUT
import platform.posix.SOCK_STREAM
import platform.posix.accept
import platform.posix.chdir
import platform.posix.close
import platform.posix.errno
import platform.posix.fchdir
import platform.posix.fcntl
import platform.posix.flock
import platform.posix.getpeereid
import platform.posix.getuid
import platform.posix.listen
import platform.posix.open
import platform.posix.poll
import platform.posix.pollfd
import platform.posix.read
import platform.posix.socket
import platform.posix.umask
import platform.posix.write

private const val NEWLINE = '\n'.code.toByte()

/** macOS allows 104 bytes for a socket's path, the closing zero included. */
private const val SOCKET_PATH_LIMIT = 104

private const val OWNER_ONLY = 0x180 // rw-------
private const val NOT_OWNER = 0x3F // ---rwxrwx

/** Splits what a descriptor delivers into lines. */
internal class LineReader(private val fd: Int) {
    private var pending = ByteArray(0)
    private val chunk = ByteArray(64 * 1024)

    /**
     * Reads once and returns the lines that are now complete: none if only part of a line came,
     * or a signal arrived first. Null when the other side has closed.
     */
    fun receive(): List<String>? {
        val count = chunk.usePinned { read(fd, it.addressOf(0), chunk.size.convert()) }.toInt()
        if (count < 0 && errno == EINTR) return emptyList()
        if (count <= 0) return null
        val unscanned = pending.size
        pending += chunk.copyOf(count)
        val lines = ArrayList<String>()
        var start = 0
        for (index in unscanned until pending.size) {
            if (pending[index] == NEWLINE) {
                lines += pending.decodeToString(start, index)
                start = index + 1
            }
        }
        if (start > 0) pending = pending.copyOfRange(start, pending.size)
        return lines
    }
}

/** Writes the whole line, waiting for room if it has to. False if the other side is gone. */
internal fun writeLine(fd: Int, line: String): Boolean {
    val bytes = (line + "\n").encodeToByteArray()
    var offset = 0
    while (offset < bytes.size) {
        val count = bytes.usePinned { write(fd, it.addressOf(offset), (bytes.size - offset).convert()) }
        when {
            count > 0 -> offset += count.toInt()
            errno != EINTR -> return false
        }
    }
    return true
}

internal class Ready(val readable: Set<Int>, val writable: Set<Int>)

/**
 * Waits until one of [reading] has something to read (or has closed) or one of [writing] has
 * room. Nothing is ready when the time ran out or a signal arrived first.
 */
internal fun waitFor(reading: List<Int>, writing: List<Int> = emptyList(), timeoutMillis: Int = -1): Ready = memScoped {
    val fds = (reading + writing).distinct()
    val polled = allocArray<pollfd>(fds.size)
    fds.forEachIndexed { index, fd ->
        polled[index].fd = fd
        polled[index].events = ((if (fd in reading) POLLIN else 0) or (if (fd in writing) POLLOUT else 0)).toShort()
        polled[index].revents = 0
    }
    val closed = POLLHUP or POLLERR or POLLNVAL
    if (poll(polled, fds.size.convert(), timeoutMillis) <= 0) {
        Ready(emptySet(), emptySet())
    } else {
        fun ready(index: Int, flags: Int) = polled[index].revents.toInt() and flags != 0
        Ready(
            readable = fds.filterIndexedTo(HashSet()) { index, fd -> fd in reading && ready(index, POLLIN or closed) },
            writable = fds.filterIndexedTo(HashSet()) { index, fd -> fd in writing && ready(index, POLLOUT) },
        )
    }
}

/** Keeps a descriptor of ours out of every process started later. */
internal fun closeOnExec(fd: Int) {
    fcntl(fd, F_SETFD, FD_CLOEXEC)
}

/**
 * A Unix socket that [use] has bound or connected to [path], or null if that failed. [use] is
 * given the path to name the socket by: a path too long for a socket's address is reached by
 * its file name, from inside its directory.
 */
private fun unixSocket(path: String, use: (Int, String) -> Int): Int? {
    val fd = socket(AF_UNIX, SOCK_STREAM, 0)
    if (fd < 0) throw FileError("could not create a socket: ${lastError()}")
    closeOnExec(fd)
    val status =
        if (path.encodeToByteArray().size < SOCKET_PATH_LIMIT) {
            use(fd, path)
        } else {
            inDirectory(path.substringBeforeLast('/')) { use(fd, path.substringAfterLast('/')) } ?: -1
        }
    if (status == 0) return fd
    close(fd)
    return null
}

/** Runs [block] with [directory] as the current one, and comes back. Null if it is not reachable. */
private fun <T> inDirectory(directory: String, block: () -> T): T? {
    val back = open(".", O_RDONLY or O_CLOEXEC)
    if (back < 0) return null
    try {
        return if (chdir(directory) == 0) block() else null
    } finally {
        fchdir(back)
        close(back)
    }
}

/** A socket at [path] that only this user can connect to. */
internal fun listenAt(path: String): Int = unixSocket(path) { fd, name ->
    // Made without access for anyone else, rather than made and then closed to them.
    val mask = umask(NOT_OWNER.convert())
    val bound = kmpcli_unix_bind(fd, name)
    umask(mask)
    if (bound == 0) listen(fd, 16) else -1
} ?: throw FileError("could not listen at $path: ${lastError()}")

/** Null when nobody is listening at [path]. */
internal fun connectTo(path: String): Int? = unixSocket(path) { fd, name -> kmpcli_unix_connect(fd, name) }

/**
 * The next connection to a socket from [listenAt], or null if there was none after all. One
 * from another user is turned away, whatever the permissions of the socket's file say.
 */
internal fun acceptOn(listener: Int): Int? {
    val fd = accept(listener, null, null).takeIf { it >= 0 } ?: return null
    closeOnExec(fd)
    val mine =
        memScoped {
            val user = alloc<UIntVar>()
            val group = alloc<UIntVar>()
            getpeereid(fd, user.ptr, group.ptr) == 0 && user.value == getuid()
        }
    if (mine) return fd
    close(fd)
    return null
}

private fun openLockFile(path: String): Int = open(path, O_CREAT or O_RDWR or O_CLOEXEC, OWNER_ONLY).takeIf { it >= 0 }
    ?: throw FileError("could not open $path: ${lastError()}")

/** Runs [block] while holding [path] as a lock that other processes wait for. */
internal fun <T> locked(path: String, block: () -> T): T {
    val fd = openLockFile(path)
    try {
        while (flock(fd, LOCK_EX) != 0 && errno == EINTR) {
            // A signal arrived; keep waiting for the lock.
        }
        return block()
    } finally {
        close(fd)
    }
}

/** Takes [path] as a lock for the life of this process. False if another process holds it. */
internal fun holdLock(path: String): Boolean {
    val fd = openLockFile(path)
    if (flock(fd, LOCK_EX or LOCK_NB) == 0) return true
    close(fd)
    return false
}

/** The file this process was started from. */
internal fun executablePath(): String = memScoped {
    val size = alloc<UIntVar>()
    size.value = PATH_MAX.convert()
    val buffer = allocArray<ByteVar>(PATH_MAX)
    if (kmpcli_executable(buffer, size.ptr) != 0) throw FileError("could not find the kmpcli executable")
    buffer.toKString()
}

/** This process's environment, as `NAME=value`. */
internal fun environment(): List<String> {
    val entries = kmpcli_environ() ?: return emptyList()
    return generateSequence(0) { it + 1 }.map { entries[it]?.toKString() }.takeWhile { it != null }.filterNotNull().toList()
}
