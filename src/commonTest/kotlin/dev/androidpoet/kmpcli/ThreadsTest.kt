package dev.androidpoet.kmpcli

import dev.androidpoet.kmpcli.model.DiffStat
import dev.androidpoet.kmpcli.model.ThreadEvent
import dev.androidpoet.kmpcli.model.ThreadInfo
import dev.androidpoet.kmpcli.model.ThreadMatch
import dev.androidpoet.kmpcli.model.age
import dev.androidpoet.kmpcli.model.latestIn
import dev.androidpoet.kmpcli.model.matching
import dev.androidpoet.kmpcli.model.parseShortStat
import dev.androidpoet.kmpcli.model.titleFor
import dev.androidpoet.kmpcli.model.turnChanges
import kotlin.test.Test
import kotlin.test.assertEquals

class ThreadsTest {
    private fun thread(id: String, cwd: String = "/a", updatedAt: Long = 0) =
        ThreadInfo(id = id, cwd = cwd, createdAt = 0, updatedAt = updatedAt)

    @Test
    fun test_latestIn_severalDirectories_picksTheNewestOfTheGivenOne() {
        val threads = listOf(thread("old", updatedAt = 1), thread("new", updatedAt = 2), thread("other", "/b", 9))

        assertEquals("new", threads.latestIn("/a")?.id)
        assertEquals(null, threads.latestIn("/c"))
    }

    @Test
    fun test_latestIn_worktreeThread_isFoundUnderTheDirectoryItWasStartedFrom() {
        val threads = listOf(thread("plain", updatedAt = 1), thread("wt", "/home/worktrees/wt", 2).copy(worktreeOf = "/a"))

        assertEquals("wt", threads.latestIn("/a")?.id)
        assertEquals(null, threads.latestIn("/home/worktrees/wt"))
    }

    @Test
    fun test_parseShortStat_gitOutput_readsFilesInsertionsAndDeletions() {
        assertEquals(DiffStat(2, 3, 1), parseShortStat(" 2 files changed, 3 insertions(+), 1 deletion(-)\n"))
        assertEquals(DiffStat(1, 0, 4), parseShortStat(" 1 file changed, 4 deletions(-)"))
        assertEquals(null, parseShortStat(""))
    }

    @Test
    fun test_turnChanges_turnsWithAndWithoutChanges_numbersThemByPrompt() {
        val first = ThreadEvent.Changes("a", "b", 1, 1, 0)
        val third = ThreadEvent.Changes("c", "d", 2, 0, 5)
        val events = listOf(ThreadEvent.UserMessage("1"), first, ThreadEvent.UserMessage("2"), ThreadEvent.UserMessage("3"), third)

        assertEquals(listOf(1 to first, 3 to third), events.turnChanges())
    }

    @Test
    fun test_matching_uniquePrefix_findsTheThread() {
        val threads = listOf(thread("ab12"), thread("cd34"))

        assertEquals(ThreadMatch.Found(threads[1]), threads.matching("cd"))
    }

    @Test
    fun test_matching_sharedPrefix_isAmbiguousUnlessItIsAFullId() {
        val threads = listOf(thread("ab"), thread("ab12"))

        assertEquals(ThreadMatch.Ambiguous(listOf("ab", "ab12")), threads.matching("a"))
        assertEquals(ThreadMatch.Found(threads[0]), threads.matching("ab"))
        assertEquals(ThreadMatch.None, threads.matching("zz"))
    }

    @Test
    fun test_titleFor_longMultilinePrompt_usesTheFirstLineTruncated() {
        val title = titleFor("\n" + "x".repeat(100) + "\nsecond")

        assertEquals("x".repeat(72) + "…", title)
    }

    @Test
    fun test_age_acrossUnits_usesTheLargestWholeUnit() {
        val minute = 60_000L

        assertEquals(listOf("now", "5m", "3h", "2d"), listOf(0, 5 * minute, 200 * minute, 3000 * minute).map { age(0, it) })
    }
}
