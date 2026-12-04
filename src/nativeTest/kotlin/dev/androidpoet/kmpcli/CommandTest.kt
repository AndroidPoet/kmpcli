package dev.androidpoet.kmpcli

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class CommandTest {
    @Test
    fun test_runCommand_successfulCommand_returnsItsOutputAndZero() {
        val result = runCommand("/bin/sh", "-c", "echo out; echo err >&2")

        assertEquals(CommandResult(0, "out\nerr\n"), result)
    }

    @Test
    fun test_runCommand_withoutErrors_dropsStderr() {
        val result = runCommand("/bin/sh", "-c", "echo out; echo err >&2", errors = false)

        assertEquals("out\n", result.output)
    }

    @Test
    fun test_runCommand_failingCommand_returnsItsExitCode() {
        assertEquals(3, runCommand("/bin/sh", "-c", "exit 3").exitCode)
    }

    @Test
    fun test_runCommand_manyInARowWhileAnAgentIsOpen_neverFailsToStart() {
        val agent = AgentProcess("/bin/sh", listOf("-c", "read line"))

        val results = List(300) { runCommand("env", "KMPCLI_TEST=$it", "/bin/sh", "-c", "echo \$KMPCLI_TEST").output.trim() }

        assertEquals(List(300) { it.toString() }, results)
        agent.close()
    }

    @Test
    fun test_runCommand_missingProgram_failsNamingIt() {
        assertFailsWith<SpawnError> { runCommand("kmpcli-no-such-program") }
    }
}
