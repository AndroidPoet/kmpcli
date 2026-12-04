package dev.androidpoet.kmpcli

import dev.androidpoet.kmpcli.model.ThreadEvent
import dev.androidpoet.kmpcli.model.ThreadInfo
import dev.androidpoet.kmpcli.model.ThreadJson
import kotlinx.serialization.SerializationException

/**
 * Threads on disk: `threads.json` is the index, `threads/<id>.jsonl` is one thread's
 * append-only event log. The index is changed under a lock, since the background service and
 * the commands run from terminals both write it.
 */
internal class Store(val home: String) {
    private val index = "$home/threads.json"

    fun threads(): List<ThreadInfo> {
        val text = readText(index) ?: return emptyList()
        return try {
            ThreadJson.decodeFromString(text)
        } catch (error: SerializationException) {
            throw FileError("$index is not readable as a thread list: ${error.message}")
        }
    }

    /** Adds the thread, or replaces the one with the same id. */
    fun save(thread: ThreadInfo) = changeIndex { threads -> threads.filter { it.id != thread.id } + thread }

    fun delete(id: String) {
        changeIndex { threads -> threads.filter { it.id != id } }
        deleteFile(log(id))
    }

    fun events(id: String): List<ThreadEvent> = readText(log(id)).orEmpty().lineSequence()
        .filter { it.isNotBlank() }
        // A line cut short by a crash is dropped; every other line is still good.
        .mapNotNull { runCatching { ThreadJson.decodeFromString<ThreadEvent>(it) }.getOrNull() }
        .toList()

    fun append(id: String, event: ThreadEvent) {
        makeDirs("$home/threads")
        appendText(log(id), ThreadJson.encodeToString(event) + "\n")
    }

    private fun changeIndex(change: (List<ThreadInfo>) -> List<ThreadInfo>) {
        makeDirs(home)
        locked("$home/threads.lock") { writeTextAtomically(index, ThreadJson.encodeToString(change(threads()))) }
    }

    private fun log(id: String) = "$home/threads/$id.jsonl"
}
