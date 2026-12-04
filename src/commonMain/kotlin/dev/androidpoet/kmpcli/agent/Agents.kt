package dev.androidpoet.kmpcli.agent

import dev.androidpoet.kmpcli.model.PermissionMode
import kotlinx.serialization.json.JsonObject

/**
 * One agent process's side of a thread, in that agent's own protocol. Pure: it turns lines read
 * from the agent and commands from the user into thread events and lines to write back.
 */
interface Conversation {
    val turnActive: Boolean

    /** The agent's own id for the conversation, used to pick it up again in a new process. */
    val sessionId: String?

    /** What to send as soon as the process is running. */
    fun open(): Step = Step()

    fun onLine(line: JsonObject): Step

    fun onCommand(command: AgentCommand): Step

    /** The process is gone. Ends the running turn, if any. */
    fun onExit(): Step

    /** False if the mode only takes effect in a new process. */
    fun onMode(mode: PermissionMode): Boolean = false
}

/** A coding agent kmpcli can run, and the command line that starts it. */
data class Agent(
    val name: String,
    val command: List<String>,
    /** Speaks the Agent Client Protocol; otherwise it is Claude Code. */
    val acp: Boolean,
    /** The option that picks the model on the command line, if the agent has one. */
    val modelFlag: String? = null,
) {
    val takesModel: Boolean get() = !acp || modelFlag != null
}

const val DEFAULT_AGENT = "claude"
const val AGENT_NAMES = "claude, gemini, opencode, or acp:<command> for any other ACP agent"

/** [claudeProgram] stands in for `claude`, which is how tests run a scripted agent. */
fun agentNamed(name: String, claudeProgram: String = "claude"): Agent? = when {
    name == DEFAULT_AGENT -> Agent(name, listOf(claudeProgram), acp = false)
    name == "gemini" -> Agent(name, listOf("gemini", "--acp"), acp = true, modelFlag = "-m")
    name == "opencode" -> Agent(name, listOf("opencode", "acp"), acp = true)
    name.startsWith("acp:") ->
        name.removePrefix("acp:").split(' ').filter { it.isNotEmpty() }.takeIf { it.isNotEmpty() }
            ?.let { Agent(name, it, acp = true) }
    else -> null
}

/** A process to start and the conversation to hold with it. */
class AgentSession(val command: List<String>, val conversation: Conversation)

fun Agent.session(spec: SessionSpec): AgentSession = if (acp) {
    val model = if (modelFlag != null && spec.model != null) listOf(modelFlag, spec.model) else emptyList()
    AgentSession(command + model, AcpConversation(spec, name))
} else {
    AgentSession(command + claudeArgs(spec), ClaudeConversation())
}
