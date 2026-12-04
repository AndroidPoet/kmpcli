package dev.androidpoet.kmpcli

import dev.androidpoet.kmpcli.model.ThreadInfo
import dev.androidpoet.kmpcli.service.Attention
import dev.androidpoet.kmpcli.service.notifyCommand
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class NotificationTest {
    private val thread = ThreadInfo(id = "ab12", cwd = "/work", title = "fix \"it\"", createdAt = 1, updatedAt = 1)

    @Test
    fun test_notifyCommand_nothingSet_showsAMacNotificationWithTheTextsAsArguments() {
        val command = notifyCommand(null, thread, Attention.NeedsApproval)

        assertEquals("osascript", command?.first())
        assertEquals(listOf("fix \"it\" (kmpcli -r ab12)", "kmpcli: thread needs your approval"), command?.takeLast(2))
    }

    @Test
    fun test_notifyCommand_setToOff_isNothing() {
        val command = notifyCommand("off", thread, Attention.Finished)

        assertNull(command)
    }

    @Test
    fun test_notifyCommand_setToAProgram_runsItWithTheThreadAndTheReason() {
        val command = notifyCommand("/bin/tell", thread, Attention.Failed)

        assertEquals(listOf("/bin/tell", "ab12", "failed", "fix \"it\""), command)
    }
}
