package dev.androidpoet.kmpcli

import dev.androidpoet.kmpcli.agent.AgentCommand
import dev.androidpoet.kmpcli.agent.ClaudeConversation
import dev.androidpoet.kmpcli.agent.SessionSpec
import dev.androidpoet.kmpcli.agent.claudeArgs
import dev.androidpoet.kmpcli.model.ApprovalDecision
import dev.androidpoet.kmpcli.model.PermissionMode
import dev.androidpoet.kmpcli.model.ThreadEvent
import dev.androidpoet.kmpcli.model.TurnStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

private const val WRITE_REQUEST =
    """{"type":"control_request","request_id":"req-1","request":{"subtype":"can_use_tool","tool_name":"Write",
       "input":{"file_path":"a.txt","content":"hi"},"permission_suggestions":[{"type":"setMode"}],"tool_use_id":"toolu_1"}}"""
private const val RESULT_OK = """{"type":"result","subtype":"success","is_error":false,"usage":{"input_tokens":3,"output_tokens":5}}"""
private const val RESULT_ERROR = """{"type":"result","subtype":"error_during_execution","is_error":true,"result":"boom"}"""

private const val TOOL_STOPPED =
    """{"type":"user","message":{"content":[{"type":"tool_result","tool_use_id":"toolu_1","is_error":true,
       "content":"stopped by the user"}]}}"""

class ClaudeConversationTest {
    private fun started(): ClaudeConversation = ClaudeConversation().also { it.onCommand(AgentCommand.Prompt("go")) }

    @Test
    fun test_prompt_whenIdle_logsTheMessageAndSendsItToTheAgent() {
        val conversation = ClaudeConversation()

        val step = conversation.onCommand(AgentCommand.Prompt("fix the bug"))

        assertEquals(listOf<ThreadEvent>(ThreadEvent.UserMessage("fix the bug")), step.events)
        assertEquals(
            json("""{"type":"user","message":{"role":"user","content":[{"type":"text","text":"fix the bug"}]}}"""),
            step.send.single(),
        )
        assertTrue(conversation.turnActive)
    }

    @Test
    fun test_prompt_whileATurnRuns_isIgnored() {
        val conversation = started()

        val step = conversation.onCommand(AgentCommand.Prompt("second"))

        assertTrue(step.events.isEmpty() && step.send.isEmpty())
    }

    @Test
    fun test_result_success_endsTheTurnAsCompletedWithUsage() {
        val conversation = started()

        val step = conversation.onLine(json(RESULT_OK))

        val completed = step.events.single() as ThreadEvent.TurnCompleted
        assertEquals(TurnStatus.Completed, completed.status)
        assertEquals(3L to 5L, completed.usage?.let { it.inputTokens to it.outputTokens })
        assertFalse(conversation.turnActive)
    }

    @Test
    fun test_result_error_endsTheTurnAsFailedWithTheAgentsMessage() {
        val conversation = started()

        val step = conversation.onLine(json(RESULT_ERROR))

        val completed = step.events.single() as ThreadEvent.TurnCompleted
        assertEquals(TurnStatus.Failed to "boom", completed.status to completed.error)
    }

    @Test
    fun test_interrupt_duringATurn_sendsAnInterruptAndTheErrorResultCountsAsInterrupted() {
        val conversation = started()

        val interrupt = conversation.onCommand(AgentCommand.Interrupt)
        val end = conversation.onLine(json(RESULT_ERROR))

        assertEquals(json("""{"subtype":"interrupt"}"""), interrupt.send.single()["request"])
        assertEquals(
            listOf<ThreadEvent>(ThreadEvent.TurnCompleted(TurnStatus.Interrupted)),
            end.events.map {
                (it as ThreadEvent.TurnCompleted).copy(usage = null)
            },
        )
    }

    @Test
    fun test_toolResult_failedAfterAnInterrupt_losesClaudesNoteToTheModel() {
        val conversation = started()
        conversation.onCommand(AgentCommand.Interrupt)

        val step = conversation.onLine(json(TOOL_STOPPED))

        assertEquals(listOf<ThreadEvent>(ThreadEvent.ToolCompleted("toolu_1", ok = false, output = "")), step.events)
    }

    @Test
    fun test_toolResult_failedWithoutAnInterrupt_keepsItsOutput() {
        val conversation = started()

        val step = conversation.onLine(json(TOOL_STOPPED))

        assertEquals(listOf<ThreadEvent>(ThreadEvent.ToolCompleted("toolu_1", ok = false, output = "stopped by the user")), step.events)
    }

    @Test
    fun test_interrupt_whenIdle_sendsNothing() {
        val step = ClaudeConversation().onCommand(AgentCommand.Interrupt)

        assertTrue(step.send.isEmpty())
    }

    @Test
    fun test_approval_allow_returnsTheOriginalInputToTheAgent() {
        val conversation = started()
        conversation.onLine(json(WRITE_REQUEST))

        val step = conversation.onCommand(AgentCommand.Approval("req-1", ApprovalDecision.Allow))

        assertEquals(listOf<ThreadEvent>(ThreadEvent.ApprovalResolved("req-1", ApprovalDecision.Allow)), step.events)
        assertEquals(
            json(
                """{"type":"control_response","response":{"subtype":"success","request_id":"req-1",
                   "response":{"behavior":"allow","updatedInput":{"file_path":"a.txt","content":"hi"}}}}""",
            ),
            step.send.single(),
        )
    }

    @Test
    fun test_approval_allowSession_passesBackTheAgentsPermissionSuggestions() {
        val conversation = started()
        conversation.onLine(json(WRITE_REQUEST))

        val step = conversation.onCommand(AgentCommand.Approval("req-1", ApprovalDecision.AllowSession))

        val response = step.send.single()["response"]!!.jsonObject["response"]!!.jsonObject
        assertEquals(json("""{"p":[{"type":"setMode"}]}""")["p"], response["updatedPermissions"])
    }

    @Test
    fun test_approval_deny_tellsTheAgentToStop() {
        val conversation = started()
        conversation.onLine(json(WRITE_REQUEST))

        val step = conversation.onCommand(AgentCommand.Approval("req-1", ApprovalDecision.Deny))

        val response = step.send.single()["response"]!!.jsonObject["response"]!!.jsonObject
        assertEquals(json("""{"behavior":"deny","message":"The user denied this action."}"""), response)
    }

    @Test
    fun test_approval_answeredTwice_secondAnswerIsIgnored() {
        val conversation = started()
        conversation.onLine(json(WRITE_REQUEST))
        conversation.onCommand(AgentCommand.Approval("req-1", ApprovalDecision.Allow))

        val step = conversation.onCommand(AgentCommand.Approval("req-1", ApprovalDecision.Deny))

        assertTrue(step.events.isEmpty() && step.send.isEmpty())
    }

    @Test
    fun test_cancelRequest_fromTheAgent_resolvesTheApprovalAsCancelled() {
        val conversation = started()
        conversation.onLine(json(WRITE_REQUEST))

        val step = conversation.onLine(json("""{"type":"control_cancel_request","request_id":"req-1"}"""))

        assertEquals(listOf<ThreadEvent>(ThreadEvent.ApprovalResolved("req-1", ApprovalDecision.Cancelled)), step.events)
    }

    @Test
    fun test_exit_duringATurnWithAnOpenApproval_cancelsItThenFailsTheTurn() {
        val conversation = started()
        conversation.onLine(json(WRITE_REQUEST))

        val step = conversation.onExit()

        assertEquals(
            listOf(
                ThreadEvent.ApprovalResolved("req-1", ApprovalDecision.Cancelled),
                ThreadEvent.TurnCompleted(TurnStatus.Failed, "Claude Code exited before the turn finished"),
            ),
            step.events,
        )
    }

    @Test
    fun test_exit_whenIdle_logsNothing() {
        val step = ClaudeConversation().onExit()

        assertTrue(step.events.isEmpty())
    }

    @Test
    fun test_claudeArgs_resumedAutoEditThread_setsModeModelAndResume() {
        val spec = SessionSpec(PermissionMode.AutoEdit, model = "opus", resume = "abc")

        val args = claudeArgs(spec)

        assertEquals(
            "-p --input-format stream-json --output-format stream-json --verbose --include-partial-messages " +
                "--permission-prompt-tool stdio --permission-mode acceptEdits --model opus --resume abc",
            args.joinToString(" "),
        )
    }

    @Test
    fun test_claudeArgs_withInstructions_appendsThemToTheSystemPrompt() {
        val spec = SessionSpec(PermissionMode.Supervised, instructions = "be careful")

        val args = claudeArgs(spec)

        assertEquals(listOf("--append-system-prompt", "be careful"), args.takeLast(2))
    }

    @Test
    fun test_claudeArgs_withoutInstructions_leavesTheSystemPromptAlone() {
        val spec = SessionSpec(PermissionMode.Supervised)

        val args = claudeArgs(spec)

        assertEquals(false, "--append-system-prompt" in args)
    }
}
