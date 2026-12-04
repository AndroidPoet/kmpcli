package dev.androidpoet.kmpcli.agent

import dev.androidpoet.kmpcli.model.ThreadEvent
import dev.androidpoet.kmpcli.model.ToolKind
import dev.androidpoet.kmpcli.model.TurnStatus
import dev.androidpoet.kmpcli.model.Usage
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

private const val TITLE_LIMIT = 160

/**
 * Turns the lines Claude Code prints in `--output-format stream-json` into [ThreadEvent]s.
 * Pure: no I/O, one instance per agent process.
 */
class ClaudeTranslator {
    /** Claude Code's session id, known after its `init` line. */
    var sessionId: String? = null
        private set

    /**
     * Claude Code prices every turn as if an API key paid for it. With a subscription login
     * nothing is charged per turn, and the figure would read as a bill.
     */
    private var billedPerTurn = true

    private var messageId = ""

    /**
     * The text or thinking block currently streaming. Its final form arrives in the next
     * `assistant` line, which carries no block index of its own.
     */
    private var openItem: String? = null
    private var fallbackItems = 0

    fun onLine(line: JsonObject): List<ThreadEvent> {
        // Messages produced inside a subagent belong to the tool call that spawned it.
        if (line["parent_tool_use_id"].let { it != null && it !is JsonNull }) return emptyList()
        return when (line.str("type")) {
            "system" -> {
                if (line.str("subtype") == "init") {
                    sessionId = line.str("session_id") ?: sessionId
                    billedPerTurn = line.str("apiKeySource") != "none"
                }
                emptyList()
            }
            "stream_event" -> onStreamEvent(line.obj("event"))
            "assistant" -> onAssistant(line.obj("message"))
            "user" -> onToolResults(line.obj("message")?.get("content"))
            "control_request" -> onControlRequest(line)
            "result" -> listOf(onResult(line, billedPerTurn))
            else -> emptyList()
        }
    }

    private fun onStreamEvent(event: JsonObject?): List<ThreadEvent> {
        event ?: return emptyList()
        val itemId = "$messageId:${event.long("index") ?: 0}"
        when (event.str("type")) {
            "message_start" -> {
                messageId = event.obj("message")?.str("id").orEmpty()
                openItem = null
            }
            "content_block_start" -> {
                val type = event.obj("content_block")?.str("type")
                openItem = itemId.takeIf { type == "text" || type == "thinking" }
            }
            "content_block_delta" -> {
                val delta = event.obj("delta")
                return when (delta?.str("type")) {
                    "text_delta" -> listOf(ThreadEvent.AssistantDelta(itemId, delta.str("text").orEmpty()))
                    "thinking_delta" -> listOf(ThreadEvent.ReasoningDelta(itemId, delta.str("thinking").orEmpty()))
                    else -> emptyList()
                }
            }
        }
        return emptyList()
    }

    private fun onAssistant(message: JsonObject?): List<ThreadEvent> {
        val id = message?.str("id").orEmpty()
        return message.blocks("content").mapNotNull { block ->
            when (block.str("type")) {
                "text" -> {
                    val itemId = textItemId(id)
                    block.str("text")?.takeIf { it.isNotEmpty() }?.let { ThreadEvent.AssistantMessage(itemId, it) }
                }
                "thinking" -> {
                    val itemId = textItemId(id)
                    block.str("thinking")?.takeIf { it.isNotEmpty() }?.let { ThreadEvent.Reasoning(itemId, it) }
                }
                "tool_use" -> {
                    val name = block.str("name") ?: "tool"
                    val input = block["input"] ?: JsonNull
                    ThreadEvent.ToolStarted(block.str("id").orEmpty(), toolKind(name), toolTitle(name, input), input)
                }
                else -> null
            }
        }
    }

    private fun textItemId(id: String): String {
        val open = openItem
        openItem = null
        if (open != null && id == messageId) return open
        fallbackItems += 1
        return "$id:f$fallbackItems"
    }
}

private fun onToolResults(content: JsonElement?): List<ThreadEvent> = (content as? JsonArray).orEmpty()
    .filterIsInstance<JsonObject>()
    .filter { it.str("type") == "tool_result" }
    .map { block ->
        ThreadEvent.ToolCompleted(
            itemId = block.str("tool_use_id").orEmpty(),
            ok = (block["is_error"] as? JsonPrimitive)?.booleanOrNull != true,
            output = contentText(block["content"]),
        )
    }

private fun contentText(content: JsonElement?): String = when (content) {
    is JsonPrimitive -> content.takeIf { it.isString }?.content.orEmpty()
    is JsonArray -> content.filterIsInstance<JsonObject>().mapNotNull { it.str("text") }.joinToString("\n")
    else -> ""
}

private fun onControlRequest(line: JsonObject): List<ThreadEvent> {
    val request = line.obj("request")
    if (request?.str("subtype") != "can_use_tool") return emptyList()
    val name = request.str("tool_name") ?: "tool"
    return listOf(
        ThreadEvent.ApprovalRequested(
            approvalId = line.str("request_id").orEmpty(),
            kind = toolKind(name),
            title = toolTitle(name, request["input"] ?: JsonNull),
        ),
    )
}

private fun onResult(line: JsonObject, billedPerTurn: Boolean): ThreadEvent.TurnCompleted {
    val failed = (line["is_error"] as? JsonPrimitive)?.booleanOrNull == true
    val usage = line.obj("usage")
    return ThreadEvent.TurnCompleted(
        status = if (failed) TurnStatus.Failed else TurnStatus.Completed,
        error =
        if (failed) {
            line.str("result")?.takeIf { it.isNotEmpty() } ?: line.str("subtype") ?: "the agent reported an error"
        } else {
            null
        },
        usage =
        Usage(
            // Cached prompt tokens are reported apart from `input_tokens`; all three were read.
            inputTokens =
            listOf("input_tokens", "cache_read_input_tokens", "cache_creation_input_tokens")
                .sumOf { usage?.long(it) ?: 0 },
            outputTokens = usage?.long("output_tokens") ?: 0,
            costUsd = (line["total_cost_usd"] as? JsonPrimitive)?.doubleOrNull.takeIf { billedPerTurn },
        ),
    )
}

internal fun toolKind(name: String): ToolKind = when (name) {
    "Bash", "BashOutput", "KillShell" -> ToolKind.Command
    "Write", "Edit", "MultiEdit", "NotebookEdit" -> ToolKind.Edit
    "Read", "Grep", "Glob", "LS" -> ToolKind.Read
    "WebFetch", "WebSearch" -> ToolKind.Web
    "Task", "Agent" -> ToolKind.Agent
    else -> if (name.startsWith("mcp__")) ToolKind.Mcp else ToolKind.Other
}

internal fun toolTitle(name: String, input: JsonElement): String {
    val fields = input as? JsonObject
    val detail =
        listOf("command", "file_path", "notebook_path", "pattern", "url", "query", "description")
            .firstNotNullOfOrNull { fields?.str(it) }
    val title = detail?.lineSequence()?.firstOrNull() ?: name
    return if (title.length > TITLE_LIMIT) title.take(TITLE_LIMIT) + "…" else title
}

internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull

private fun JsonObject?.blocks(key: String): List<JsonObject> = (this?.get(key) as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
