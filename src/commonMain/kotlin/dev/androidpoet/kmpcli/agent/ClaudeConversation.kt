package dev.androidpoet.kmpcli.agent

import dev.androidpoet.kmpcli.model.ApprovalDecision
import dev.androidpoet.kmpcli.model.PermissionMode
import dev.androidpoet.kmpcli.model.ThreadEvent
import dev.androidpoet.kmpcli.model.TurnStatus
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

data class SessionSpec(
    val mode: PermissionMode,
    val model: String? = null,
    /** The agent's session id from an earlier process, if the thread has one. */
    val resume: String? = null,
    /** The directory the agent works in. */
    val cwd: String = "",
    /** Added to the agent's own instructions, for an agent that takes any. */
    val instructions: String? = null,
)

/** Arguments that put Claude Code into its stream-json control protocol. */
fun claudeArgs(spec: SessionSpec): List<String> = buildList {
    add("-p")
    addAll(listOf("--input-format", "stream-json", "--output-format", "stream-json"))
    addAll(listOf("--verbose", "--include-partial-messages"))
    addAll(listOf("--permission-prompt-tool", "stdio"))
    addAll(listOf("--permission-mode", spec.mode.claudeMode))
    spec.model?.let { addAll(listOf("--model", it)) }
    spec.resume?.let { addAll(listOf("--resume", it)) }
    spec.instructions?.let { addAll(listOf("--append-system-prompt", it)) }
}

sealed interface AgentCommand {
    data class Prompt(val text: String) : AgentCommand

    data object Interrupt : AgentCommand

    data class Approval(val approvalId: String, val decision: ApprovalDecision) : AgentCommand
}

/** What one input did: events for the thread log, and lines to write to the agent's stdin. */
data class Step(val events: List<ThreadEvent> = emptyList(), val send: List<JsonObject> = emptyList())

/**
 * The state of one Claude Code process across turns: which turn is running, which permission
 * prompts are unanswered, whether an interrupt was asked for. Pure; the caller owns the pipes.
 */
class ClaudeConversation : Conversation {
    private val translator = ClaudeTranslator()

    /** Unanswered `can_use_tool` requests by request id. */
    private val pending = LinkedHashMap<String, JsonObject>()
    private var interrupting = false
    private var controlRequests = 0

    override var turnActive = false
        private set

    override val sessionId: String? get() = translator.sessionId

    override fun onLine(line: JsonObject): Step {
        val events = mutableListOf<ThreadEvent>()
        val requestId = line.str("request_id")
        when (line.str("type")) {
            "control_request" ->
                line.obj("request")?.takeIf { it.str("subtype") == "can_use_tool" }?.let { request ->
                    if (requestId != null) pending[requestId] = request
                }
            "control_cancel_request" -> if (requestId != null) events += resolve(requestId, ApprovalDecision.Cancelled)
        }
        for (event in translator.onLine(line)) {
            events +=
                when {
                    event is ThreadEvent.TurnCompleted -> endTurn(event)
                    // What Claude Code reports for a tool it stopped is its note to the model, not the tool's output.
                    event is ThreadEvent.ToolCompleted && !event.ok && interrupting -> listOf(event.copy(output = ""))
                    else -> listOf(event)
                }
        }
        return Step(events)
    }

    override fun onCommand(command: AgentCommand): Step = when (command) {
        is AgentCommand.Prompt -> {
            if (turnActive) {
                Step()
            } else {
                turnActive = true
                interrupting = false
                Step(listOf(ThreadEvent.UserMessage(command.text)), listOf(userLine(command.text)))
            }
        }
        AgentCommand.Interrupt -> {
            if (!turnActive) {
                Step()
            } else {
                interrupting = true
                controlRequests += 1
                Step(send = listOf(interruptLine("kmpcli-$controlRequests")))
            }
        }
        is AgentCommand.Approval -> {
            val request = pending[command.approvalId]
            if (request == null) {
                Step()
            } else {
                Step(
                    resolve(command.approvalId, command.decision),
                    listOf(approvalLine(command.approvalId, approvalResponse(request, command.decision))),
                )
            }
        }
    }

    override fun onExit(): Step = Step(endTurn(ThreadEvent.TurnCompleted(TurnStatus.Failed, "Claude Code exited before the turn finished")))

    private fun resolve(approvalId: String, decision: ApprovalDecision): List<ThreadEvent> = if (pending.remove(approvalId) != null) {
        listOf(ThreadEvent.ApprovalResolved(approvalId, decision))
    } else {
        emptyList()
    }

    private fun endTurn(reported: ThreadEvent.TurnCompleted): List<ThreadEvent> {
        if (!turnActive) return emptyList()
        turnActive = false
        val events = pending.keys.toList().flatMap { resolve(it, ApprovalDecision.Cancelled) }
        val status = if (interrupting) TurnStatus.Interrupted else reported.status
        interrupting = false
        return events + reported.copy(status = status, error = reported.error.takeIf { status == TurnStatus.Failed })
    }
}

private fun userLine(text: String): JsonObject = buildJsonObject {
    put("type", "user")
    putJsonObject("message") {
        put("role", "user")
        putJsonArray("content") {
            add(
                buildJsonObject {
                    put("type", "text")
                    put("text", text)
                },
            )
        }
    }
}

private fun interruptLine(requestId: String): JsonObject = buildJsonObject {
    put("type", "control_request")
    put("request_id", requestId)
    putJsonObject("request") { put("subtype", "interrupt") }
}

private fun approvalLine(requestId: String, response: JsonObject): JsonObject = buildJsonObject {
    put("type", "control_response")
    putJsonObject("response") {
        put("subtype", "success")
        put("request_id", requestId)
        put("response", response)
    }
}

internal fun approvalResponse(request: JsonObject, decision: ApprovalDecision): JsonObject = buildJsonObject {
    when (decision) {
        ApprovalDecision.Allow, ApprovalDecision.AllowSession -> {
            put("behavior", "allow")
            put("updatedInput", request["input"] ?: JsonNull)
            if (decision == ApprovalDecision.AllowSession) {
                put("updatedPermissions", request["permission_suggestions"] as? JsonArray ?: buildJsonArray {})
            }
        }
        ApprovalDecision.Deny, ApprovalDecision.Cancelled -> {
            put("behavior", "deny")
            put("message", "The user denied this action.")
        }
    }
}
