package dev.androidpoet.kmpcli

import dev.androidpoet.kmpcli.model.ThreadEvent
import dev.androidpoet.kmpcli.model.ThreadInfo
import dev.androidpoet.kmpcli.model.TurnStatus
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class StoreTest {
    private val home = "${env("TMPDIR") ?: "/tmp"}/kmpcli-test-${Random.nextInt().toUInt()}"
    private val store = Store(home)
    private val thread = ThreadInfo(id = "ab12", cwd = "/work", title = "first", createdAt = 1, updatedAt = 1)

    @Test
    fun test_threads_emptyHome_returnsNothing() {
        assertEquals(emptyList(), store.threads())
        assertEquals(emptyList(), store.events("ab12"))
    }

    @Test
    fun test_save_sameIdTwice_replacesTheThread() {
        store.save(thread)

        store.save(thread.copy(title = "renamed", agentSessionId = "s1"))

        assertEquals(listOf(thread.copy(title = "renamed", agentSessionId = "s1")), Store(home).threads())
    }

    @Test
    fun test_append_severalEvents_readsThemBackInOrder() {
        val events = listOf(ThreadEvent.UserMessage("hi\nthere"), ThreadEvent.TurnCompleted(TurnStatus.Completed))

        events.forEach { store.append("ab12", it) }

        assertEquals(events, Store(home).events("ab12"))
    }

    @Test
    fun test_events_logCutShortByACrash_keepsTheWholeLines() {
        store.append("ab12", ThreadEvent.UserMessage("hi"))
        appendText("$home/threads/ab12.jsonl", """{"type":"assistant_mess""")

        assertEquals(listOf<ThreadEvent>(ThreadEvent.UserMessage("hi")), store.events("ab12"))
    }

    @Test
    fun test_delete_existingThread_removesItAndItsLog() {
        store.save(thread)
        store.append(thread.id, ThreadEvent.UserMessage("hi"))

        store.delete(thread.id)

        assertEquals(emptyList(), store.threads())
        assertEquals(emptyList(), store.events(thread.id))
    }

    @Test
    fun test_threads_unreadableIndex_failsNamingTheFile() {
        makeDirs(home)
        writeTextAtomically("$home/threads.json", "not json")

        val error = assertFailsWith<FileError> { store.threads() }

        assertEquals(true, error.message?.startsWith("$home/threads.json is not readable"))
    }
}
