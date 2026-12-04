package dev.androidpoet.kmpcli.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/** How much the agent may do without asking. Claude Code enforces these itself. */
@Serializable
enum class PermissionMode(val flag: String, val claudeMode: String) {
    @SerialName("supervised")
    Supervised("supervised", "default"),

    @SerialName("auto_edit")
    AutoEdit("auto-edit", "acceptEdits"),

    @SerialName("full_access")
    FullAccess("full-access", "bypassPermissions"),
    ;

    companion object {
        fun fromFlag(flag: String): PermissionMode? = entries.find { it.flag == flag }
    }
}

@Serializable
enum class ToolKind(val label: String) {
    @SerialName("command")
    Command("run"),

    @SerialName("edit")
    Edit("edit"),

    @SerialName("read")
    Read("read"),

    @SerialName("web")
    Web("web"),

    @SerialName("agent")
    Agent("agent"),

    @SerialName("mcp")
    Mcp("mcp"),

    @SerialName("other")
    Other("tool"),
}

@Serializable
enum class TurnStatus {
    @SerialName("completed")
    Completed,

    @SerialName("interrupted")
    Interrupted,

    @SerialName("failed")
    Failed,
}

@Serializable
enum class ApprovalDecision {
    @SerialName("allow")
    Allow,

    /** Allow, and stop asking for the same kind of action for the rest of the session. */
    @SerialName("allow_session")
    AllowSession,

    @SerialName("deny")
    Deny,

    /** The agent withdrew the request, or the turn ended before anyone answered. */
    @SerialName("cancelled")
    Cancelled,
}

@Serializable
data class Usage(val inputTokens: Long, val outputTokens: Long, val costUsd: Double? = null)

/** One entry of a thread's append-only log. Deltas are shown live but never stored. */
@Serializable
sealed interface ThreadEvent {
    @Serializable
    @SerialName("user_message")
    data class UserMessage(val text: String) : ThreadEvent

    @Serializable
    @SerialName("assistant_delta")
    data class AssistantDelta(val itemId: String, val text: String) : ThreadEvent

    @Serializable
    @SerialName("assistant_message")
    data class AssistantMessage(val itemId: String, val text: String) : ThreadEvent

    @Serializable
    @SerialName("reasoning_delta")
    data class ReasoningDelta(val itemId: String, val text: String) : ThreadEvent

    @Serializable
    @SerialName("reasoning")
    data class Reasoning(val itemId: String, val text: String) : ThreadEvent

    @Serializable
    @SerialName("tool_started")
    data class ToolStarted(val itemId: String, val kind: ToolKind, val title: String, val input: JsonElement) : ThreadEvent

    @Serializable
    @SerialName("tool_completed")
    data class ToolCompleted(val itemId: String, val ok: Boolean, val output: String) : ThreadEvent

    @Serializable
    @SerialName("approval_requested")
    data class ApprovalRequested(val approvalId: String, val kind: ToolKind, val title: String) : ThreadEvent

    @Serializable
    @SerialName("approval_resolved")
    data class ApprovalResolved(val approvalId: String, val decision: ApprovalDecision) : ThreadEvent

    @Serializable
    @SerialName("turn_completed")
    data class TurnCompleted(val status: TurnStatus, val error: String? = null, val usage: Usage? = null) : ThreadEvent

    /** What a turn did to the files, as two checkpoints of the working tree. */
    @Serializable
    @SerialName("changes")
    data class Changes(val before: String, val after: String, val files: Int, val insertions: Int, val deletions: Int) : ThreadEvent

    @Serializable
    @SerialName("notice")
    data class Notice(val text: String) : ThreadEvent
}

val ThreadEvent.isEphemeral: Boolean
    get() = this is ThreadEvent.AssistantDelta || this is ThreadEvent.ReasoningDelta

/** A conversation with the agent, bound to the directory it works in. */
@Serializable
data class ThreadInfo(
    val id: String,
    val cwd: String,
    val title: String = "",
    val mode: PermissionMode = PermissionMode.Supervised,
    val model: String? = null,
    /** Which agent runs the thread: a name `agentNamed` knows. */
    val agent: String = "claude",
    /** The agent's own session id, used to resume the conversation in a new process. */
    val agentSessionId: String? = null,
    /** Set when [cwd] is a git worktree made for this thread: the directory it was started from. */
    val worktreeOf: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
)
