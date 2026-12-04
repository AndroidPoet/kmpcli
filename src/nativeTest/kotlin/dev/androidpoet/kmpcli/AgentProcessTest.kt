package dev.androidpoet.kmpcli

import platform.posix.kill
import platform.posix.usleep
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AgentProcessTest {
    /** Everything the process prints until it closes its output. */
    private fun AgentProcess.allLines(): List<String> = generateSequence { receive() }.flatten().toList()

    @Test
    fun test_receive_childEchoesInput_returnsEachWholeLineThenTheEnd() {
        val process = AgentProcess("/bin/sh", listOf("-c", "read a; echo \"got \$a\"; printf 'second\\nunfinished'"))

        val wrote = process.writeLine("héllo")
        val lines = process.allLines()

        assertTrue(wrote)
        assertEquals(listOf("got héllo", "second"), lines)
        process.close()
    }

    @Test
    fun test_receive_lineLargerThanOneChunk_arrivesWhole() {
        val process = AgentProcess("/bin/sh", listOf("-c", "head -c 200000 /dev/zero | tr '\\0' x; echo"))

        val lines = process.allLines()

        assertEquals(listOf(200_000), lines.map { it.length })
        process.close()
    }

    @Test
    fun test_close_childIgnoresTheRequestToEnd_endsItAnyway() {
        val process = AgentProcess("/bin/sh", listOf("-c", "trap '' TERM; echo ready; while :; do sleep 1; done"))
        process.receive()

        process.close()

        assertEquals(-1, kill(process.pid, 0))
    }

    @Test
    fun test_writeLine_childNeverReads_givesUpInsteadOfWaiting() {
        val process = AgentProcess("/bin/sh", listOf("-c", "sleep 30"))

        val wrote = process.writeLine("x".repeat(1_000_000))

        assertFalse(wrote)
        process.close()
    }

    @Test
    fun test_kill_childIgnoresTheRequestToEnd_closesItsOutput() {
        val process = AgentProcess("/bin/sh", listOf("-c", "trap '' TERM; while :; do sleep 1; done"))

        process.kill()

        assertEquals(emptyList(), process.allLines())
        process.close()
    }

    @Test
    fun test_isAlive_afterTheChildExits_isFalse() {
        val process = AgentProcess("/bin/sh", listOf("-c", "exit 0"))

        process.allLines()
        // Its output closes a moment before it has exited.
        var checks = 0
        while (process.isAlive() && checks++ < 100) usleep(10_000u)

        assertFalse(process.isAlive())
    }

    @Test
    fun test_spawn_directoryAndEnvironmentGiven_childStartsThereWithThem() {
        val process =
            AgentProcess("sh", listOf("-c", "pwd; echo \$KMPCLI_TEST_MARK"), "/usr/bin", listOf("PATH=/bin", "KMPCLI_TEST_MARK=given"))

        val lines = process.allLines()

        assertEquals(listOf("/usr/bin", "given"), lines)
        process.close()
    }

    @Test
    fun test_spawn_directoryMissing_failsNamingIt() {
        val error = assertFailsWith<SpawnError> { AgentProcess("/bin/sh", emptyList(), directory = "/kmpcli-no-such-directory") }

        assertTrue(error.message!!.startsWith("the directory /kmpcli-no-such-directory is not reachable"))
    }

    @Test
    fun test_spawn_missingProgram_failsNamingIt() {
        val error = assertFailsWith<SpawnError> { AgentProcess("kmpcli-no-such-program", emptyList()) }

        assertTrue(error.message!!.startsWith("could not start `kmpcli-no-such-program`"))
    }

    @Test
    fun test_close_agentStartedThroughALauncher_stopsTheLaunchersChildrenToo() {
        val process = AgentProcess("/bin/sh", listOf("-c", "sleep 600 & echo \$!; wait"))
        val child = generateSequence { process.receive() }.flatten().first().toInt()

        process.close()

        // The child is signalled, not waited for, so give it a moment to go.
        val gone = (1..100).any { (kill(child, 0) != 0).also { gone -> if (!gone) usleep(20_000u) } }
        assertTrue(gone)
    }
}
