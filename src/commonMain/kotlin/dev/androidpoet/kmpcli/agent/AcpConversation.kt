package dev.androidpoet.kmpcli.agent

import dev.androidpoet.kmpcli.model.ApprovalDecision
import dev.androidpoet.kmpcli.model.PermissionMode
import dev.androidpoet.kmpcli.model.ThreadEvent
import dev.androidpoet.kmpcli.model.ToolKind
import dev.androidpoet.kmpcli.model.TurnStatus
import dev.androidpoet.kmpcli.model.Usage
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

private const val METHOD_NOT_FOUND = -32601
private val EDIT_KINDS = setOf("edit", "delete", "move")

/**
 * A conversation with any agent that speaks the Agent Client Protocol: JSON-RPC over the
 * process's stdin and stdout. The agent asks before it acts and kmpcli answers, so the
 * permission mode is enforced here and works the same for every agent.
 */
class AcpConversation(private val spec: SessionSpec, private val agentName: String) : Conversation {
    private class Permission(val requestId: JsonElement, val options: List<JsonObject>)

    private var mode = spec.mode
    private var requests = 0
    private var initializeId: Int? = null
    private var sessionRequestId: Int? = null
    private var promptId: Int? = null

    /** An earlier session is being loaded: the agent replays its history, which is already logged. */
    private var loading = false

    /** The session is new and has not been given [SessionSpec.instructions] yet; a loaded one has them in its history. */
    private var uninstructed = false

    /** The prompt of a turn that started before the session was ready. */
    private var queued: String? = null

    /** Why no session could be opened; every later turn fails with it. */
    private var broken: String? = null
    private var interrupting = false
    private val pending = LinkedHashMap<String, Permission>()
    private val runningTools = HashSet<String>()
    private val heldTools = HashMap<String, JsonObject>()

    /** The message or thought being streamed. */
    private var textItem: String? = null
    private var textIsThought = false
    private val text = StringBuilder()
    private var items = 0

    override var turnActive = false
        private set

    override var sessionId: String? = null
        private set

    override fun open(): Step {
        initializeId = ++requests
        return Step(
            send =
            listOf(
                request(requests, "initialize") {
                    put("protocolVersion", 1)
                    putJsonObject("clientCapabilities") {
                        putJsonObject("fs") {
                            put("readTextFile", false)
                            put("writeTextFile", false)
                        }
                        put("terminal", false)
                    }
                },
            ),
        )
    }

    override fun onLine(line: JsonObject): Step {
        val method = line.str("method")
        val id = line["id"]
        return when {
            method == "session/request_permission" && id != null -> onPermissionRequest(id, line.obj("params"))
            method == "session/update" -> Step(if (turnActive && !loading) onUpdate(line.obj("params")?.obj("update")) else emptyList())
            method != null && id != null -> Step(send = listOf(errorReply(id, "kmpcli does not support $method")))
            method == null -> onResponse((id as? JsonPrimitive)?.longOrNull?.toInt(), line)
            else -> Step()
        }
    }

    override fun onCommand(command: AgentCommand): Step = when (command) {
        is AgentCommand.Prompt -> {
            if (turnActive) {
                Step()
            } else {
                turnActive = true
                interrupting = false
                broken?.let { return Step(listOf(ThreadEvent.UserMessage(command.text)) + endTurn(TurnStatus.Failed, it)) }
                val session = sessionId
                val send = if (session == null) emptyList<JsonObject>().also { queued = command.text } else listOf(promptLine(command.text))
                Step(listOf(ThreadEvent.UserMessage(command.text)), send)
            }
        }
        AgentCommand.Interrupt -> interrupt()
        is AgentCommand.Approval -> {
            val permission = pending[command.approvalId]
            if (permission == null) {
                Step()
            } else {
                Step(resolve(command.approvalId, command.decision), listOf(permission.answer(command.decision)))
            }
        }
    }

    override fun onExit(): Step = Step(endTurn(TurnStatus.Failed, "$agentName exited before the turn finished"))

    override fun onMode(mode: PermissionMode): Boolean {
        this.mode = mode
        return true
    }

    private fun interrupt(): Step {
        val session = sessionId
        if (!turnActive) return Step()
        // Nothing was sent to the agent yet, so there is nothing to wait for.
        if (session == null || promptId == null) return Step(endTurn(TurnStatus.Interrupted))
        interrupting = true
        val answers = pending.values.map { it.answer(ApprovalDecision.Cancelled) }
        val events = pending.keys.toList().flatMap { resolve(it, ApprovalDecision.Cancelled) }
        return Step(events, answers + notification("session/cancel") { put("sessionId", session) })
    }

    private fun onResponse(id: Int?, line: JsonObject): Step {
        val result = line.obj("result")
        val error = line.obj("error")?.let { it.str("message") ?: "the agent reported an error" }
        return when (id) {
            null -> Step()
            initializeId -> {
                initializeId = null
                if (error != null) return noSession(error)
                val canLoad = (result?.obj("agentCapabilities")?.get("loadSession") as? JsonPrimitive)?.content == "true"
                val earlier = spec.resume?.takeIf { canLoad }
                val notice =
                    if (spec.resume != null && !canLoad) {
                        listOf(ThreadEvent.Notice("$agentName cannot reload an earlier conversation; this is a new one"))
                    } else {
                        emptyList()
                    }
                loading = earlier != null
                Step(notice, listOf(sessionLine(earlier)))
            }
            sessionRequestId -> {
                sessionRequestId = null
                when {
                    error != null && loading -> {
                        loading = false
                        Step(
                            listOf(ThreadEvent.Notice("the earlier conversation could not be reloaded ($error); this is a new one")),
                            listOf(sessionLine(null)),
                        )
                    }
                    error != null -> noSession(error)
                    else -> {
                        sessionId = if (loading) spec.resume else result?.str("sessionId")
                        uninstructed = !loading
                        loading = false
                        if (sessionId == null) return noSession("$agentName did not open a session")
                        Step(send = listOfNotNull(queued?.takeIf { turnActive }?.let(::promptLine)).also { queued = null })
                    }
                }
            }
            promptId -> {
                promptId = null
                val stop = result?.str("stopReason")
                when {
                    error != null -> Step(endTurn(TurnStatus.Failed, error))
                    stop == "cancelled" -> Step(endTurn(TurnStatus.Interrupted))
                    stop == "refusal" -> Step(endTurn(TurnStatus.Failed, "$agentName refused the request"))
                    else -> Step(endTurn(TurnStatus.Completed, usage = usage(result?.obj("usage"))))
                }
            }
            else -> Step()
        }
    }

    private fun noSession(error: String): Step {
        broken = error
        return Step(endTurn(TurnStatus.Failed, error))
    }

    private fun onPermissionRequest(id: JsonElement, params: JsonObject?): Step {
        val call = params?.obj("toolCall")
        val options = (params?.get("options") as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
        val permission = Permission(id, options)
        val kind = call?.str("kind")
        val allowed = mode == PermissionMode.FullAccess || (mode == PermissionMode.AutoEdit && kind in EDIT_KINDS)
        // Once the turn was asked to stop, nothing more is allowed and nobody is asked.
        val live = turnActive && !interrupting
        if (allowed || !live) {
            return Step(send = listOf(permission.answer(if (allowed && live) ApprovalDecision.Allow else ApprovalDecision.Cancelled)))
        }
        val approvalId = (id as? JsonPrimitive)?.content ?: id.toString()
        pending[approvalId] = permission
        val started = call?.let { startTool(it, now = true) }.orEmpty()
        return Step(started + ThreadEvent.ApprovalRequested(approvalId, acpToolKind(kind), call?.str("title") ?: "an action"))
    }

    private fun onUpdate(update: JsonObject?): List<ThreadEvent> = when (update?.str("sessionUpdate")) {
        "agent_message_chunk" -> onText(update, thought = false)
        "agent_thought_chunk" -> onText(update, thought = true)
        "tool_call", "tool_call_update" -> startTool(update) + finishTool(update)
        else -> emptyList()
    }

    private fun onText(update: JsonObject, thought: Boolean): List<ThreadEvent> {
        val chunk = update.obj("content")?.takeIf { it.str("type") == "text" }?.str("text").orEmpty()
        if (chunk.isEmpty()) return emptyList()
        val closed = if (textItem != null && textIsThought != thought) closeText() else emptyList()
        val item = textItem ?: "${if (thought) "thought" else "message"}-${++items}".also { textItem = it }
        textIsThought = thought
        text.append(chunk)
        return closed + if (thought) ThreadEvent.ReasoningDelta(item, chunk) else ThreadEvent.AssistantDelta(item, chunk)
    }

    /** The agent sends text only in pieces; the whole message is what the thread keeps. */
    private fun closeText(): List<ThreadEvent> {
        val item = textItem ?: return emptyList()
        val whole = text.toString()
        textItem = null
        text.clear()
        return listOf(if (textIsThought) ThreadEvent.Reasoning(item, whole) else ThreadEvent.AssistantMessage(item, whole))
    }

    /**
     * Announces a tool call once. Agents name a call before they know its details and fill
     * them in with updates, so the call is held until it has input, starts, or needs approval.
     */
    private fun startTool(update: JsonObject, now: Boolean = false): List<ThreadEvent> {
        val id = update.str("toolCallId") ?: return emptyList()
        if (id in runningTools) return emptyList()
        val known = heldTools[id].orEmpty()
        val call = JsonObject(known + update.filter { (key, value) -> key !in known || (value as? JsonObject)?.isEmpty() != true })
        val input = call["rawInput"] as? JsonObject ?: JsonObject(emptyMap())
        val title = call.str("title")
        if (title == null || !(now || input.isNotEmpty() || call.str("status") != "pending")) {
            heldTools[id] = call
            return emptyList()
        }
        heldTools.remove(id)
        runningTools += id
        return closeText() + ThreadEvent.ToolStarted(id, acpToolKind(call.str("kind")), title, input)
    }

    private fun finishTool(call: JsonObject): List<ThreadEvent> {
        val id = call.str("toolCallId") ?: return emptyList()
        val status = call.str("status")
        if (status != "completed" && status != "failed") return emptyList()
        if (!runningTools.remove(id)) return emptyList()
        return listOf(ThreadEvent.ToolCompleted(id, ok = status == "completed", output = toolOutput(call)))
    }

    private fun resolve(approvalId: String, decision: ApprovalDecision): List<ThreadEvent> =
        if (pending.remove(approvalId) != null) listOf(ThreadEvent.ApprovalResolved(approvalId, decision)) else emptyList()

    private fun endTurn(status: TurnStatus, error: String? = null, usage: Usage? = null): List<ThreadEvent> {
        if (!turnActive) return emptyList()
        turnActive = false
        queued = null
        runningTools.clear()
        heldTools.clear()
        val events = closeText() + pending.keys.toList().flatMap { resolve(it, ApprovalDecision.Cancelled) }
        val final = if (interrupting) TurnStatus.Interrupted else status
        interrupting = false
        return events + ThreadEvent.TurnCompleted(final, error.takeIf { final == TurnStatus.Failed }, usage)
    }

    private fun sessionLine(earlier: String?): JsonObject {
        sessionRequestId = ++requests
        return request(requests, if (earlier == null) "session/new" else "session/load") {
            earlier?.let { put("sessionId", it) }
            put("cwd", spec.cwd)
            putJsonArray("mcpServers") {}
        }
    }

    private fun promptLine(prompt: String): JsonObject {
        promptId = ++requests
        return request(requests, "session/prompt") {
            put("sessionId", sessionId)
            // ACP has no place for instructions, so they come before the first prompt of a session.
            putJsonArray("prompt") {
                spec.instructions?.takeIf { uninstructed }?.let { add(textBlock(it)) }
                add(textBlock(prompt))
            }
            uninstructed = false
        }
    }

    private fun textBlock(text: String): JsonObject = buildJsonObject {
        put("type", "text")
        put("text", text)
    }

    private fun Permission.answer(decision: ApprovalDecision): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", requestId)
        putJsonObject("result") { put("outcome", permissionOutcome(options, decision)) }
    }
}

/** The agent's own option that best matches the decision; cancelled when it offers none. */
internal fun permissionOutcome(options: List<JsonObject>, decision: ApprovalDecision): JsonObject {
    val wanted =
        when (decision) {
            ApprovalDecision.Allow -> listOf("allow_once", "allow_always")
            ApprovalDecision.AllowSession -> listOf("allow_always", "allow_once")
            ApprovalDecision.Deny -> listOf("reject_once", "reject_always")
            ApprovalDecision.Cancelled -> emptyList()
        }
    val option = wanted.firstNotNullOfOrNull { kind -> options.find { it.str("kind") == kind } }?.str("optionId")
    return buildJsonObject {
        put("outcome", if (option == null) "cancelled" else "selected")
        option?.let { put("optionId", it) }
    }
}

private fun acpToolKind(kind: String?): ToolKind = when (kind) {
    "read", "search" -> ToolKind.Read
    in EDIT_KINDS -> ToolKind.Edit
    "execute" -> ToolKind.Command
    "fetch" -> ToolKind.Web
    else -> ToolKind.Other
}

private fun toolOutput(call: JsonObject): String {
    val shown =
        (call["content"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
            .mapNotNull { it.obj("content")?.str("text") }
            .joinToString("\n")
    return shown.ifEmpty { call.str("rawOutput").orEmpty() }
}

private fun usage(usage: JsonObject?): Usage? {
    val input = (usage?.get("inputTokens") as? JsonPrimitive)?.longOrNull ?: return null
    val output = (usage["outputTokens"] as? JsonPrimitive)?.longOrNull ?: return null
    return Usage(input, output)
}

private fun request(id: Int, method: String, params: JsonObjectBuilder.() -> Unit): JsonObject = buildJsonObject {
    put("jsonrpc", "2.0")
    put("id", id)
    put("method", method)
    put("params", buildJsonObject(params))
}

private fun notification(method: String, params: JsonObjectBuilder.() -> Unit): JsonObject = buildJsonObject {
    put("jsonrpc", "2.0")
    put("method", method)
    put("params", buildJsonObject(params))
}

private fun errorReply(id: JsonElement, message: String): JsonObject = buildJsonObject {
    put("jsonrpc", "2.0")
    put("id", id)
    putJsonObject("error") {
        put("code", METHOD_NOT_FOUND)
        put("message", message)
    }
}
