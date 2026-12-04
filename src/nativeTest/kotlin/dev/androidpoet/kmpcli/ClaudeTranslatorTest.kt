package dev.androidpoet.kmpcli

import dev.androidpoet.kmpcli.agent.ClaudeTranslator
import dev.androidpoet.kmpcli.model.ThreadEvent
import dev.androidpoet.kmpcli.model.ToolKind
import dev.androidpoet.kmpcli.model.TurnStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Runs the translator over a stream recorded from the real Claude Code CLI. */
class ClaudeTranslatorTest {
    private val translator = ClaudeTranslator()
    private val events: List<ThreadEvent> =
        readText("${env("KMPCLI_FIXTURES")}/claude_write_approval.jsonl")!!.lines()
            .filter { it.isNotBlank() }
            .flatMap { translator.onLine(Json.parseToJsonElement(it).jsonObject) }

    @Test
    fun test_translate_recordedSession_capturesSessionId() {
        assertEquals("6d740a7a-872e-4080-993a-26c36f35e057", translator.sessionId)
    }

    @Test
    fun test_translate_recordedWrite_requestsApprovalForTheWriteTool() {
        val approval = events.filterIsInstance<ThreadEvent.ApprovalRequested>().first()

        assertEquals(
            ThreadEvent.ApprovalRequested("41a04d7b-ef43-4f63-b4d1-1d90aa212d0b", ToolKind.Edit, "/work/demo/hello.txt"),
            approval,
        )
    }

    @Test
    fun test_translate_recordedSession_streamedDeltasEqualFinalMessages() {
        val streamed = events.filterIsInstance<ThreadEvent.AssistantDelta>().groupBy({ it.itemId }, { it.text })

        val finals = events.filterIsInstance<ThreadEvent.AssistantMessage>()

        assertEquals(2, finals.size)
        finals.forEach { assertEquals(it.text, streamed[it.itemId]?.joinToString("")) }
    }

    @Test
    fun test_translate_recordedSession_everyToolCallStartsThenCompletes() {
        val started = mutableListOf<String>()
        val completed = mutableListOf<ThreadEvent.ToolCompleted>()

        for (event in events) {
            if (event is ThreadEvent.ToolStarted) started += event.itemId
            if (event is ThreadEvent.ToolCompleted) {
                assertTrue(event.itemId in started, "${event.itemId} completed before starting")
                completed += event
            }
        }

        assertEquals(4, started.size)
        assertEquals(started, completed.map { it.itemId })
        assertTrue(completed.none { it.ok })
    }

    @Test
    fun test_translate_recordedSession_endsWithOneCompletedTurnAndUsage() {
        val ended = events.filterIsInstance<ThreadEvent.TurnCompleted>()

        val last = events.last() as ThreadEvent.TurnCompleted
        assertEquals(1, ended.size)
        assertEquals(TurnStatus.Completed to null, last.status to last.error)
        assertTrue(last.usage!!.outputTokens > 0 && last.usage.inputTokens > 10_000)
    }

    @Test
    fun test_translate_subscriptionLogin_leavesTheCostOut() {
        val result = turnResult(apiKeySource = "none")

        assertEquals(null, result.usage!!.costUsd)
    }

    @Test
    fun test_translate_apiKeyLogin_keepsTheCost() {
        val result = turnResult(apiKeySource = "ANTHROPIC_API_KEY")

        assertEquals(0.25, result.usage!!.costUsd)
    }

    private fun turnResult(apiKeySource: String): ThreadEvent.TurnCompleted {
        val fresh = ClaudeTranslator()
        val lines =
            listOf(
                """{"type":"system","subtype":"init","session_id":"s","apiKeySource":"$apiKeySource"}""",
                """{"type":"result","is_error":false,"total_cost_usd":0.25,"usage":{"input_tokens":1,"output_tokens":1}}""",
            )

        return lines.flatMap { fresh.onLine(Json.parseToJsonElement(it).jsonObject) }.single() as ThreadEvent.TurnCompleted
    }

    @Test
    fun test_translate_subagentMessage_isIgnored() {
        val line =
            Json.parseToJsonElement(
                """{"type":"assistant","parent_tool_use_id":"toolu_parent","message":{"id":"m","content":[{"type":"text","text":"inner"}]}}""",
            ).jsonObject

        assertTrue(ClaudeTranslator().onLine(line).isEmpty())
    }
}
