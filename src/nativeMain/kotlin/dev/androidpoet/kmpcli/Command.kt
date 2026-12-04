@file:OptIn(ExperimentalForeignApi::class)

package dev.androidpoet.kmpcli

import dev.androidpoet.kmpcli.spawn.POSIX_SPAWN_SETPGROUP
import dev.androidpoet.kmpcli.spawn.kmpcli_environ
import dev.androidpoet.kmpcli.spawn.posix_spawn_file_actions_addclose
import dev.androidpoet.kmpcli.spawn.posix_spawn_file_actions_adddup2
import dev.androidpoet.kmpcli.spawn.posix_spawn_file_actions_addopen
import dev.androidpoet.kmpcli.spawn.posix_spawn_file_actions_destroy
import dev.androidpoet.kmpcli.spawn.posix_spawn_file_actions_init
import dev.androidpoet.kmpcli.spawn.posix_spawn_file_actions_tVar
import dev.androidpoet.kmpcli.spawn.posix_spawnattr_destroy
import dev.androidpoet.kmpcli.spawn.posix_spawnattr_init
import dev.androidpoet.kmpcli.spawn.posix_spawnattr_setflags
import dev.androidpoet.kmpcli.spawn.posix_spawnattr_setpgroup
import dev.androidpoet.kmpcli.spawn.posix_spawnattr_tVar
import dev.androidpoet.kmpcli.spawn.posix_spawnp
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.allocArrayOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.cstr
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.posix.EINTR
import platform.posix.O_RDWR
import platform.posix.X_OK
import platform.posix.access
import platform.posix.chdir
import platform.posix.close
import platform.posix.errno
import platform.posix.pid_tVar
import platform.posix.pipe
import platform.posix.read
import platform.posix.strerror
import platform.posix.waitpid

internal class SpawnError(message: String) : Exception(message)

/**
 * Starts [program] (found on PATH) and returns its pid. [files] maps a descriptor in the child
 * to one of ours, [devNull] lists child descriptors to point at /dev/null, and [closing] lists
 * ours that the child must not keep. The child gets [environment] (`NAME=value`) or else this
 * process's, and starts in [directory] — which this process then stays in — or else here.
 */
internal fun spawnProcess(
    program: String,
    args: List<String>,
    files: Map<Int, Int> = emptyMap(),
    devNull: List<Int> = emptyList(),
    closing: List<Int> = emptyList(),
    ownGroup: Boolean = false,
    directory: String? = null,
    environment: List<String>? = null,
): Int = memScoped {
    if (directory != null && chdir(directory) != 0) {
        throw SpawnError("the directory $directory is not reachable: ${lastError()}")
    }
    val actions = alloc<posix_spawn_file_actions_tVar>()
    posix_spawn_file_actions_init(actions.ptr)
    files.forEach { (childFd, ours) -> posix_spawn_file_actions_adddup2(actions.ptr, ours, childFd) }
    devNull.forEach { posix_spawn_file_actions_addopen(actions.ptr, it, "/dev/null", O_RDWR, 0u) }
    closing.forEach { posix_spawn_file_actions_addclose(actions.ptr, it) }
    val attributes = alloc<posix_spawnattr_tVar>()
    posix_spawnattr_init(attributes.ptr)
    if (ownGroup) {
        posix_spawnattr_setflags(attributes.ptr, POSIX_SPAWN_SETPGROUP.toShort())
        posix_spawnattr_setpgroup(attributes.ptr, 0)
    }
    // argv must end with a null pointer, which `toCStringArray` does not add.
    val argv = allocArrayOf((listOf(program) + args).map { it.cstr.getPointer(this) } + null)
    val child = alloc<pid_tVar>()
    val status =
        posix_spawnp(
            child.ptr,
            environment?.let { onPath(program, it) } ?: program,
            actions.ptr,
            attributes.ptr,
            argv,
            environment?.let { allocArrayOf(it.map { entry -> entry.cstr.getPointer(this) } + null) } ?: kmpcli_environ(),
        )
    posix_spawn_file_actions_destroy(actions.ptr)
    posix_spawnattr_destroy(attributes.ptr)
    if (status != 0) throw SpawnError("could not start `$program`: ${strerror(status)?.toKString()}")
    child.value
}

/** Where [program] is on the PATH of [environment]; posix_spawnp would search this process's. */
private fun onPath(program: String, environment: List<String>): String? {
    if ('/' in program) return null
    val path = environment.firstOrNull { it.startsWith("PATH=") }?.removePrefix("PATH=") ?: return null
    return path.split(':').map { "${it.ifEmpty { "." }}/$program" }.firstOrNull { access(it, X_OK) == 0 }
}

internal data class CommandResult(val exitCode: Int, val output: String) {
    val ok: Boolean get() = exitCode == 0
}

/**
 * Runs a command to its end and returns what it printed: stdout, and stderr too unless
 * [errors] is false.
 */
internal fun runCommand(program: String, vararg args: String, errors: Boolean = true): CommandResult = memScoped {
    val output = allocArray<IntVar>(2)
    if (pipe(output) != 0) throw SpawnError("could not create a pipe: ${lastError()}")
    val pid =
        try {
            spawnProcess(
                program,
                args.toList(),
                files = if (errors) mapOf(1 to output[1], 2 to output[1]) else mapOf(1 to output[1]),
                devNull = if (errors) listOf(0) else listOf(0, 2),
                closing = listOf(output[0], output[1]),
            )
        } catch (error: SpawnError) {
            close(output[0])
            throw error
        } finally {
            close(output[1])
        }
    var bytes = ByteArray(0)
    val chunk = ByteArray(64 * 1024)
    while (true) {
        val count = chunk.usePinned { read(output[0], it.addressOf(0), chunk.size.convert()) }.toInt()
        if (count > 0) {
            bytes += chunk.copyOf(count)
        } else if (count == 0 || errno != EINTR) {
            break
        }
    }
    close(output[0])
    CommandResult(waitFor(pid), bytes.decodeToString())
}

/** Runs a command on this terminal — it may page, colour or ask — and returns its exit code. */
internal fun runOnTerminal(program: String, vararg args: String): Int = waitFor(spawnProcess(program, args.toList()))

private fun waitFor(pid: Int): Int = memScoped {
    val status = alloc<IntVar>()
    while (waitpid(pid, status.ptr, 0) < 0 && errno == EINTR) {
        // A signal for kmpcli arrived; the child is still running.
    }
    val signal = status.value and 0x7f
    if (signal == 0) (status.value shr 8) and 0xff else 128 + signal
}
