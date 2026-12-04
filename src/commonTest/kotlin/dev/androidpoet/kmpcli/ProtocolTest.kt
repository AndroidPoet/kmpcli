package dev.androidpoet.kmpcli

import dev.androidpoet.kmpcli.model.ApprovalDecision
import dev.androidpoet.kmpcli.model.PermissionMode
import dev.androidpoet.kmpcli.model.ThreadEvent
import dev.androidpoet.kmpcli.model.ThreadInfo
import dev.androidpoet.kmpcli.model.ThreadJson
import dev.androidpoet.kmpcli.model.TurnStatus
import dev.androidpoet.kmpcli.service.Activity
import dev.androidpoet.kmpcli.service.Reply
import dev.androidpoet.kmpcli.service.Request
import dev.androidpoet.kmpcli.service.ThreadState
import dev.androidpoet.kmpcli.service.TurnReplay
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class ProtocolTest {
    private val thread = ThreadInfo(id = "ab12", cwd = "/work", createdAt = 1, updatedAt = 1)

    @Test
    fun test_request_everyKind_survivesTheWireAsOneLine() {
        val requests =
            listOf(
                Request.Status,
                Request.Attach(thread, listOf("PATH=/bin", "NOTE=two\nlines")),
                Request.Prompt("fix\nit"),
                Request.Prompt("from a script", tied = true),
                Request.SetModel("opus"),
                Request.SetModel(null),
                Request.Interrupt,
                Request.Stop,
                Request.Approval("a1", ApprovalDecision.AllowSession),
                Request.SetMode(PermissionMode.FullAccess),
                Request.StopThread("ab12"),
                Request.Shutdown,
            )

        val lines = requests.map { ThreadJson.encodeToString<Request>(it) }

        assertEquals(requests, lines.map { ThreadJson.decodeFromString<Request>(it) })
        assertFalse(lines.any { '\n' in it })
    }

    @Test
    fun test_reply_everyKind_survivesTheWire() {
        val replies =
            listOf(
                Reply.Status("0.2.0", listOf(ThreadState("ab12", Activity.NeedsApproval))),
                Reply.Attached(thread, turnActive = true),
                Reply.Event(ThreadEvent.UserMessage("hi"), echo = true),
                Reply.Event(ThreadEvent.TurnCompleted(TurnStatus.Interrupted)),
                Reply.Settled(TurnStatus.Failed),
                Reply.Stopped,
                Reply.Refused("a turn is already running in this thread"),
            )

        val decoded = replies.map { ThreadJson.decodeFromString<Reply>(ThreadJson.encodeToString<Reply>(it)) }

        assertEquals(replies, decoded)
    }

    @Test
    fun test_add_wholeMessageArrives_dropsThePiecesItWasStreamedIn() {
        val replay = TurnReplay()
        replay.add(ThreadEvent.UserMessage("hi"))
        replay.add(ThreadEvent.AssistantDelta("m1", "hel"))
        replay.add(ThreadEvent.ReasoningDelta("r1", "hm"))
        replay.add(ThreadEvent.AssistantDelta("m1", "lo"))

        replay.add(ThreadEvent.AssistantMessage("m1", "hello"))

        assertEquals(
            listOf(ThreadEvent.UserMessage("hi"), ThreadEvent.ReasoningDelta("r1", "hm"), ThreadEvent.AssistantMessage("m1", "hello")),
            replay.events,
        )
    }

    @Test
    fun test_add_messageStillStreaming_keepsItsPiecesInOrder() {
        val replay = TurnReplay()

        replay.add(ThreadEvent.AssistantDelta("m1", "hel"))
        replay.add(ThreadEvent.AssistantDelta("m1", "lo"))

        assertEquals(listOf("hel", "lo"), replay.events.map { (it as ThreadEvent.AssistantDelta).text })
    }

    @Test
    fun test_add_wholeReasoningArrives_dropsOnlyItsOwnPieces() {
        val replay = TurnReplay()
        replay.add(ThreadEvent.ReasoningDelta("r1", "a"))
        replay.add(ThreadEvent.ReasoningDelta("r2", "b"))

        replay.add(ThreadEvent.Reasoning("r1", "a"))

        assertEquals(listOf(ThreadEvent.ReasoningDelta("r2", "b"), ThreadEvent.Reasoning("r1", "a")), replay.events)
    }

    @Test
    fun test_clear_afterATurn_leavesNothingToReplay() {
        val replay = TurnReplay()
        replay.add(ThreadEvent.UserMessage("hi"))

        replay.clear()

        assertEquals(emptyList(), replay.events)
    }
}
