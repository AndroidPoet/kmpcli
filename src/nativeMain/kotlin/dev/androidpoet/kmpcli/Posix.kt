@file:OptIn(ExperimentalForeignApi::class)

package dev.androidpoet.kmpcli

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import platform.posix.EEXIST
import platform.posix.PATH_MAX
import platform.posix.closedir
import platform.posix.errno
import platform.posix.fclose
import platform.posix.fflush
import platform.posix.fopen
import platform.posix.fread
import platform.posix.fwrite
import platform.posix.getcwd
import platform.posix.getenv
import platform.posix.isatty
import platform.posix.mkdir
import platform.posix.opendir
import platform.posix.readdir
import platform.posix.remove
import platform.posix.rename
import platform.posix.rmdir
import platform.posix.stdout
import platform.posix.strerror
import kotlin.time.Clock

internal class FileError(message: String) : Exception(message)

internal fun readText(path: String): String? {
    val file = fopen(path, "rb") ?: return null
    try {
        var bytes = ByteArray(0)
        val chunk = ByteArray(64 * 1024)
        while (true) {
            val count = chunk.usePinned { fread(it.addressOf(0), 1u, chunk.size.convert(), file) }.toInt()
            if (count <= 0) break
            bytes += chunk.copyOf(count)
        }
        return bytes.decodeToString()
    } finally {
        fclose(file)
    }
}

/** The names of what [directory] holds, in order, or nothing when it is not a directory that can be read. */
internal fun fileNames(directory: String): List<String> {
    val handle = opendir(directory) ?: return emptyList()
    try {
        return generateSequence {
            readdir(handle)
        }.map { it.pointed.d_name.toKString() }.filterNot { it == "." || it == ".." }.toList().sorted()
    } finally {
        closedir(handle)
    }
}

/** Writes through a temporary file and a rename, so a crash never leaves half a file. */
internal fun writeTextAtomically(path: String, text: String) {
    val temporary = "$path.tmp"
    write(temporary, "wb", text)
    if (rename(temporary, path) != 0) throw FileError("could not replace $path: ${lastError()}")
}

internal fun appendText(path: String, text: String) = write(path, "ab", text)

private fun write(path: String, mode: String, text: String) {
    val file = fopen(path, mode) ?: throw FileError("could not open $path: ${lastError()}")
    val bytes = text.encodeToByteArray()
    val written = if (bytes.isEmpty()) 0 else bytes.usePinned { fwrite(it.addressOf(0), 1u, bytes.size.convert(), file) }.toInt()
    if (fclose(file) != 0 || written != bytes.size) throw FileError("could not write $path: ${lastError()}")
}

internal fun makeDirs(path: String) {
    var prefix = ""
    for (segment in path.split('/')) {
        prefix += "$segment/"
        if (segment.isEmpty()) continue
        if (mkdir(prefix, 0b111_000_000.convert()) != 0 && errno != EEXIST) {
            throw FileError("could not create $prefix: ${lastError()}")
        }
    }
}

internal fun deleteFile(path: String) {
    remove(path)
}

/** False if [path] is not a directory, or not an empty one. */
internal fun removeEmptyDir(path: String): Boolean = rmdir(path) == 0

internal fun env(name: String): String? = getenv(name)?.toKString()?.takeIf { it.isNotEmpty() }

internal fun nowMillis(): Long = Clock.System.now().toEpochMilliseconds()

internal fun currentDir(): String = memScoped {
    val buffer = allocArray<ByteVar>(PATH_MAX)
    getcwd(buffer, PATH_MAX.convert())?.toKString() ?: throw FileError("could not read the current directory: ${lastError()}")
}

internal fun isTerminal(fd: Int): Boolean = isatty(fd) != 0

internal fun lastError(): String = strerror(errno)?.toKString() ?: "error $errno"

/** Prints without a newline and flushes, so streamed text appears as it arrives. */
internal fun out(text: String) {
    if (text.isEmpty()) return
    print(text)
    fflush(stdout)
}
