package dev.androidpoet.kmpcli

import dev.androidpoet.kmpcli.agent.AcpConversation
import dev.androidpoet.kmpcli.agent.AgentCommand
import dev.androidpoet.kmpcli.agent.SessionSpec
import dev.androidpoet.kmpcli.agent.agentNamed
import dev.androidpoet.kmpcli.agent.session
import dev.androidpoet.kmpcli.model.ApprovalDecision
import dev.androidpoet.kmpcli.model.PermissionMode
import dev.androidpoet.kmpcli.model.ThreadEvent
import dev.androidpoet.kmpcli.model.ToolKind
import dev.androidpoet.kmpcli.model.TurnStatus
import dev.androidpoet.kmpcli.model.Usage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

private const val INITIALIZED = """{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":1,"agentCapabilities":{"loadSession":true}}}"""
private const val INITIALIZED_NO_LOAD = """{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":1,"agentCapabilities":{}}}"""
private const val SESSION = """{"jsonrpc":"2.0","id":2,"result":{"sessionId":"s1"}}"""
private const val WRITE_CALL = """{"toolCallId":"t1","title":"Write a.txt","kind":"edit","status":"pending","rawInput":{"content":"hi"}}"""
private const val OPTIONS =
    """[{"kind":"allow_always","optionId":"always"},{"kind":"allow_once","optionId":"once"},{"kind":"reject_once","optionId":"no"}]"""
private const val PERMISSION =
    """{"jsonrpc":"2.0","id":7,"method":"session/request_permission","params":{"sessionId":"s1","toolCall":$WRITE_CALL,"options":$OPTIONS}}"""

private fun update(body: String) = json("""{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"s1","update":$body}}""")

private fun chunk(text: String, kind: String = "agent_message_chunk") =
    update("""{"sessionUpdate":"$kind","content":{"type":"text","text":"$text"}}""")

private fun selected(option: String) = json("""{"jsonrpc":"2.0","id":7,"result":{"outcome":{"outcome":"selected","optionId":"$option"}}}""")

class AcpConversationTest {
    private fun conversation(mode: PermissionMode = PermissionMode.Supervised, resume: String? = null, instructions: String? = null) =
        AcpConversation(SessionSpec(mode, resume = resume, cwd = "/work", instructions = instructions), "agent")

    private fun texts(line: JsonObject): List<String> =
        line.getValue("params").jsonObject.getValue("prompt").jsonArray.map { it.jsonObject.getValue("text").jsonPrimitive.content }

    /** A conversation whose session is open and whose first turn has been sent. */
    private fun prompted(mode: PermissionMode = PermissionMode.Supervised): AcpConversation = conversation(mode).also {
        it.open()
        it.onCommand(AgentCommand.Prompt("go"))
        it.onLine(json(INITIALIZED))
        it.onLine(json(SESSION))
    }

    @Test
    fun test_open_always_sendsInitializeWithoutClientFileOrTerminalAccess() {
        val step = conversation().open()

        assertEquals(
            json(
                """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":1,
                   "clientCapabilities":{"fs":{"readTextFile":false,"writeTextFile":false},"terminal":false}}}""",
            ),
            step.send.single(),
        )
    }

    @Test
    fun test_prompt_beforeTheSessionIsOpen_isSentOnceTheSessionOpens() {
        val conversation = conversation()
        conversation.open()

        val prompted = conversation.onCommand(AgentCommand.Prompt("go"))
        val initialized = conversation.onLine(json(INITIALIZED))
        val opened = conversation.onLine(json(SESSION))

        assertEquals(listOf<ThreadEvent>(ThreadEvent.UserMessage("go")), prompted.events)
        assertTrue(prompted.send.isEmpty())
        assertEquals(
            json("""{"jsonrpc":"2.0","id":2,"method":"session/new","params":{"cwd":"/work","mcpServers":[]}}"""),
            initialized.send.single(),
        )
        assertEquals(
            json(
                """{"jsonrpc":"2.0","id":3,"method":"session/prompt",
                   "params":{"sessionId":"s1","prompt":[{"type":"text","text":"go"}]}}""",
            ),
            opened.send.single(),
        )
        assertEquals("s1", conversation.sessionId)
    }

    @Test
    fun test_prompt_inANewSessionWithInstructions_carriesThemOnce() {
        val conversation = conversation(instructions = "the rules")
        conversation.open()
        conversation.onCommand(AgentCommand.Prompt("go"))
        conversation.onLine(json(INITIALIZED))

        val first = conversation.onLine(json(SESSION))
        conversation.onLine(json("""{"jsonrpc":"2.0","id":3,"result":{"stopReason":"end_turn"}}"""))
        val second = conversation.onCommand(AgentCommand.Prompt("again"))

        assertEquals(listOf("the rules", "go"), texts(first.send.single()))
        assertEquals(listOf("again"), texts(second.send.single()))
    }

    @Test
    fun test_prompt_inALoadedSessionWithInstructions_leavesThemOut() {
        val conversation = conversation(resume = "old", instructions = "the rules")
        conversation.open()
        conversation.onCommand(AgentCommand.Prompt("go"))
        conversation.onLine(json(INITIALIZED))

        val loaded = conversation.onLine(json("""{"jsonrpc":"2.0","id":2,"result":null}"""))

        assertEquals(listOf("go"), texts(loaded.send.single()))
    }

    @Test
    fun test_prompt_inAnOpenSession_isSentAtOnce() {
        val conversation = prompted()
        conversation.onLine(json("""{"jsonrpc":"2.0","id":3,"result":{"stopReason":"end_turn"}}"""))

        val step = conversation.onCommand(AgentCommand.Prompt("again"))

        assertEquals(JsonPrimitive("session/prompt"), step.send.single()["method"])
    }

    @Test
    fun test_resume_whenTheAgentCanLoad_loadsTheSessionAndSkipsItsReplayedHistory() {
        val conversation = conversation(resume = "old")
        conversation.open()
        conversation.onCommand(AgentCommand.Prompt("go"))

        val initialized = conversation.onLine(json(INITIALIZED))
        val replayed = conversation.onLine(chunk("from last week"))
        conversation.onLine(json("""{"jsonrpc":"2.0","id":2,"result":null}"""))

        assertEquals(
            json("""{"jsonrpc":"2.0","id":2,"method":"session/load","params":{"sessionId":"old","cwd":"/work","mcpServers":[]}}"""),
            initialized.send.single(),
        )
        assertTrue(replayed.events.isEmpty())
        assertEquals("old", conversation.sessionId)
    }

    @Test
    fun test_resume_whenTheAgentCannotLoad_startsANewSessionAndSaysSo() {
        val conversation = conversation(resume = "old")
        conversation.open()
        conversation.onCommand(AgentCommand.Prompt("go"))

        val step = conversation.onLine(json(INITIALIZED_NO_LOAD))

        assertTrue(step.events.single() is ThreadEvent.Notice)
        assertEquals(
            json("""{"jsonrpc":"2.0","id":2,"method":"session/new","params":{"cwd":"/work","mcpServers":[]}}"""),
            step.send.single(),
        )
    }

    @Test
    fun test_resume_whenLoadingFails_startsANewSessionAndSaysSo() {
        val conversation = conversation(resume = "old")
        conversation.open()
        conversation.onCommand(AgentCommand.Prompt("go"))
        conversation.onLine(json(INITIALIZED))

        val step = conversation.onLine(json("""{"jsonrpc":"2.0","id":2,"error":{"code":-32002,"message":"not found"}}"""))

        assertTrue(step.events.single() is ThreadEvent.Notice)
        assertEquals(
            json("""{"jsonrpc":"2.0","id":3,"method":"session/new","params":{"cwd":"/work","mcpServers":[]}}"""),
            step.send.single(),
        )
        assertTrue(conversation.turnActive)
    }

    @Test
    fun test_sessionNew_whenTheAgentRefuses_failsThisTurnAndEveryLaterOne() {
        val conversation = conversation()
        conversation.open()
        conversation.onCommand(AgentCommand.Prompt("go"))
        conversation.onLine(json(INITIALIZED))

        val failed = conversation.onLine(json("""{"jsonrpc":"2.0","id":2,"error":{"code":-32000,"message":"log in first"}}"""))
        val later = conversation.onCommand(AgentCommand.Prompt("again"))

        assertEquals(listOf<ThreadEvent>(ThreadEvent.TurnCompleted(TurnStatus.Failed, "log in first")), failed.events)
        assertEquals(
            listOf(ThreadEvent.UserMessage("again"), ThreadEvent.TurnCompleted(TurnStatus.Failed, "log in first")),
            later.events,
        )
        assertFalse(conversation.turnActive)
    }

    @Test
    fun test_messageChunks_followedByATool_streamAsDeltasThenOneWholeMessage() {
        val conversation = prompted()

        val first = conversation.onLine(chunk("Hel"))
        val second = conversation.onLine(chunk("lo"))
        val tool = conversation.onLine(update("""{"sessionUpdate":"tool_call",${WRITE_CALL.drop(1)}"""))

        assertEquals(listOf<ThreadEvent>(ThreadEvent.AssistantDelta("message-1", "Hel")), first.events)
        assertEquals(listOf<ThreadEvent>(ThreadEvent.AssistantDelta("message-1", "lo")), second.events)
        assertEquals(
            listOf(
                ThreadEvent.AssistantMessage("message-1", "Hello"),
                ThreadEvent.ToolStarted("t1", ToolKind.Edit, "Write a.txt", json("""{"content":"hi"}""")),
            ),
            tool.events,
        )
    }

    @Test
    fun test_toolCall_announcedBeforeItsDetails_isShownOnceTheDetailsArrive() {
        val conversation = prompted()

        val early = conversation.onLine(
            update("""{"sessionUpdate":"tool_call","toolCallId":"t2","title":"Edit","kind":"edit","status":"pending","rawInput":{}}"""),
        )
        val filled =
            conversation.onLine(
                update("""{"sessionUpdate":"tool_call_update","toolCallId":"t2","title":"Edit a.txt","rawInput":{"new_string":"x"}}"""),
            )

        assertTrue(early.events.isEmpty())
        assertEquals(
            listOf<ThreadEvent>(ThreadEvent.ToolStarted("t2", ToolKind.Edit, "Edit a.txt", json("""{"new_string":"x"}"""))),
            filled.events,
        )
    }

    @Test
    fun test_toolCall_thatFinishesWithoutEverGivingDetails_isStillShown() {
        val conversation = prompted()
        conversation.onLine(update("""{"sessionUpdate":"tool_call","toolCallId":"t2","title":"Think","kind":"think","status":"pending"}"""))

        val step = conversation.onLine(update("""{"sessionUpdate":"tool_call_update","toolCallId":"t2","status":"completed"}"""))

        assertEquals(
            listOf(
                ThreadEvent.ToolStarted("t2", ToolKind.Other, "Think", JsonObject(emptyMap())),
                ThreadEvent.ToolCompleted("t2", ok = true, output = ""),
            ),
            step.events,
        )
    }

    @Test
    fun test_thoughtChunks_followedByAMessage_closeTheThoughtFirst() {
        val conversation = prompted()
        conversation.onLine(chunk("hmm", kind = "agent_thought_chunk"))

        val step = conversation.onLine(chunk("Done"))

        assertEquals(
            listOf(ThreadEvent.Reasoning("thought-1", "hmm"), ThreadEvent.AssistantDelta("message-2", "Done")),
            step.events,
        )
    }

    @Test
    fun test_toolUpdate_whenFailed_reportsTheToolFailedWithItsOutput() {
        val conversation = prompted()
        conversation.onLine(update("""{"sessionUpdate":"tool_call",${WRITE_CALL.drop(1)}"""))

        val noStatus = conversation.onLine(update("""{"sessionUpdate":"tool_call_update","toolCallId":"t1"}"""))
        val failed =
            conversation.onLine(
                update(
                    """{"sessionUpdate":"tool_call_update","toolCallId":"t1","status":"failed",
                       "content":[{"type":"content","content":{"type":"text","text":"disk full"}}]}""",
                ),
            )

        assertTrue(noStatus.events.isEmpty())
        assertEquals(listOf<ThreadEvent>(ThreadEvent.ToolCompleted("t1", ok = false, output = "disk full")), failed.events)
    }

    @Test
    fun test_permissionRequest_whenSupervised_asksAndAnnouncesTheToolOnce() {
        val conversation = prompted()
        conversation.onLine(update("""{"sessionUpdate":"tool_call",${WRITE_CALL.drop(1)}"""))

        val step = conversation.onLine(json(PERMISSION))

        assertEquals(listOf<ThreadEvent>(ThreadEvent.ApprovalRequested("7", ToolKind.Edit, "Write a.txt")), step.events)
        assertTrue(step.send.isEmpty())
    }

    @Test
    fun test_approval_whenAllowed_selectsTheAgentsAllowOnceOption() {
        val conversation = prompted()
        conversation.onLine(json(PERMISSION))

        val step = conversation.onCommand(AgentCommand.Approval("7", ApprovalDecision.Allow))

        assertEquals(listOf<ThreadEvent>(ThreadEvent.ApprovalResolved("7", ApprovalDecision.Allow)), step.events)
        assertEquals(selected("once"), step.send.single())
    }

    @Test
    fun test_approval_whenAllowedForTheSession_selectsTheAgentsAllowAlwaysOption() {
        val conversation = prompted()
        conversation.onLine(json(PERMISSION))

        val step = conversation.onCommand(AgentCommand.Approval("7", ApprovalDecision.AllowSession))

        assertEquals(selected("always"), step.send.single())
    }

    @Test
    fun test_approval_whenDenied_selectsTheAgentsRejectOption() {
        val conversation = prompted()
        conversation.onLine(json(PERMISSION))

        val step = conversation.onCommand(AgentCommand.Approval("7", ApprovalDecision.Deny))

        assertEquals(selected("no"), step.send.single())
    }

    @Test
    fun test_permissionRequest_forAnEditInAutoEdit_isAllowedWithoutAsking() {
        val conversation = prompted(PermissionMode.AutoEdit)

        val step = conversation.onLine(json(PERMISSION))

        assertTrue(step.events.isEmpty())
        assertEquals(selected("once"), step.send.single())
    }

    @Test
    fun test_permissionRequest_forACommandInAutoEdit_stillAsks() {
        val conversation = prompted(PermissionMode.AutoEdit)

        val step = conversation.onLine(json(PERMISSION.replace("\"kind\":\"edit\"", "\"kind\":\"execute\"")))

        assertTrue(step.events.last() is ThreadEvent.ApprovalRequested)
        assertTrue(step.send.isEmpty())
    }

    @Test
    fun test_modeChange_toFullAccess_appliesToTheRunningProcess() {
        val conversation = prompted()

        val live = conversation.onMode(PermissionMode.FullAccess)
        val step = conversation.onLine(json(PERMISSION.replace("\"kind\":\"edit\"", "\"kind\":\"execute\"")))

        assertTrue(live)
        assertEquals(selected("once"), step.send.single())
    }

    @Test
    fun test_interrupt_withAnUnansweredPermission_cancelsItAndTheTurn() {
        val conversation = prompted()
        conversation.onLine(json(PERMISSION))

        val step = conversation.onCommand(AgentCommand.Interrupt)
        val ended = conversation.onLine(json("""{"jsonrpc":"2.0","id":3,"result":{"stopReason":"cancelled"}}"""))

        assertEquals(listOf<ThreadEvent>(ThreadEvent.ApprovalResolved("7", ApprovalDecision.Cancelled)), step.events)
        assertEquals(
            listOf(
                json("""{"jsonrpc":"2.0","id":7,"result":{"outcome":{"outcome":"cancelled"}}}"""),
                json("""{"jsonrpc":"2.0","method":"session/cancel","params":{"sessionId":"s1"}}"""),
            ),
            step.send,
        )
        assertEquals(listOf<ThreadEvent>(ThreadEvent.TurnCompleted(TurnStatus.Interrupted)), ended.events)
    }

    @Test
    fun test_permissionRequest_afterAnInterrupt_isCancelledWithoutAsking() {
        val conversation = prompted(PermissionMode.FullAccess)
        conversation.onCommand(AgentCommand.Interrupt)

        val step = conversation.onLine(json(PERMISSION))

        assertEquals(emptyList(), step.events)
        assertEquals(listOf(json("""{"jsonrpc":"2.0","id":7,"result":{"outcome":{"outcome":"cancelled"}}}""")), step.send)
    }

    @Test
    fun test_interrupt_beforeTheSessionIsOpen_endsTheTurnWithoutSendingThePrompt() {
        val conversation = conversation()
        conversation.open()
        conversation.onCommand(AgentCommand.Prompt("go"))

        val step = conversation.onCommand(AgentCommand.Interrupt)
        conversation.onLine(json(INITIALIZED))
        val opened = conversation.onLine(json(SESSION))

        assertEquals(listOf<ThreadEvent>(ThreadEvent.TurnCompleted(TurnStatus.Interrupted)), step.events)
        assertTrue(opened.send.isEmpty())
    }

    @Test
    fun test_promptResult_whenTheTurnEnds_closesTheMessageAndReportsUsage() {
        val conversation = prompted()
        conversation.onLine(chunk("Done"))

        val step =
            conversation.onLine(
                json("""{"jsonrpc":"2.0","id":3,"result":{"stopReason":"end_turn","usage":{"inputTokens":4,"outputTokens":9}}}"""),
            )

        assertEquals(
            listOf(
                ThreadEvent.AssistantMessage("message-1", "Done"),
                ThreadEvent.TurnCompleted(TurnStatus.Completed, usage = Usage(4, 9)),
            ),
            step.events,
        )
        assertFalse(conversation.turnActive)
    }

    @Test
    fun test_promptResult_whenItIsAnError_failsTheTurnWithTheAgentsMessage() {
        val conversation = prompted()

        val step = conversation.onLine(json("""{"jsonrpc":"2.0","id":3,"error":{"code":-32603,"message":"quota"}}"""))

        assertEquals(listOf<ThreadEvent>(ThreadEvent.TurnCompleted(TurnStatus.Failed, "quota")), step.events)
    }

    @Test
    fun test_agentRequest_forSomethingUnsupported_isAnsweredWithAnError() {
        val conversation = prompted()

        val step = conversation.onLine(json("""{"jsonrpc":"2.0","id":"x","method":"fs/read_text_file","params":{}}"""))

        assertEquals(
            json("""{"jsonrpc":"2.0","id":"x","error":{"code":-32601,"message":"kmpcli does not support fs/read_text_file"}}"""),
            step.send.single(),
        )
    }

    @Test
    fun test_exit_duringATurn_failsTheTurn() {
        val conversation = prompted()

        val step = conversation.onExit()

        assertEquals(TurnStatus.Failed, (step.events.single() as ThreadEvent.TurnCompleted).status)
    }

    @Test
    fun test_agentNamed_forAnAcpCommand_runsThatCommand() {
        val agent = agentNamed("acp:goose acp")

        assertEquals(listOf("goose", "acp"), agent?.session(SessionSpec(PermissionMode.Supervised)).let { it?.command })
        assertNull(agentNamed("acp:"))
        assertNull(agentNamed("cursor"))
    }

    @Test
    fun test_agentSession_forGeminiWithAModel_passesTheModelOnTheCommandLine() {
        val agent = agentNamed("gemini")!!

        val session = agent.session(SessionSpec(PermissionMode.Supervised, model = "pro"))

        assertEquals(listOf("gemini", "--acp", "-m", "pro"), session.command)
    }
}
