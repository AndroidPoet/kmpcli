package dev.androidpoet.kmpcli.service

import dev.androidpoet.kmpcli.model.ApprovalDecision
import dev.androidpoet.kmpcli.model.PermissionMode
import dev.androidpoet.kmpcli.model.ThreadEvent
import dev.androidpoet.kmpcli.model.ThreadInfo
import dev.androidpoet.kmpcli.model.TurnStatus
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/*
 * What a terminal and the background service say to each other: one JSON object per line over
 * a Unix socket. The service owns the agent processes and the thread logs; a terminal attaches
 * to one thread, sends what the user does and prints what comes back.
 */

@Serializable
enum class Activity(val label: String) {
    /** Open in a terminal, no turn running. */
    @SerialName("idle")
    Idle("open"),

    @SerialName("running")
    Running("running"),

    /** A turn is waiting for someone to allow or deny an action. */
    @SerialName("needs_approval")
    NeedsApproval("needs approval"),
}

@Serializable
data class ThreadState(val id: String, val activity: Activity)

@Serializable
sealed interface Request {
    @Serializable
    @SerialName("status")
    data object Status : Request

    /**
     * Follow this thread from now on. [environment] is the terminal's, as `NAME=value`, and is
     * what the agent is started with: the service may have been started from another shell.
     */
    @Serializable
    @SerialName("attach")
    data class Attach(val thread: ThreadInfo, val environment: List<String>) : Request

    /**
     * [tied] is for a terminal without a person, such as a script: its turn is stopped if the
     * terminal goes away before the turn ends, since nobody else knows the turn exists.
     */
    @Serializable
    @SerialName("prompt")
    data class Prompt(val text: String, val tied: Boolean = false) : Request

    /** Ask the agent to stop the turn. */
    @Serializable
    @SerialName("interrupt")
    data object Interrupt : Request

    /** Stop the turn now, ending the agent's process if it has not stopped by itself. */
    @Serializable
    @SerialName("stop")
    data object Stop : Request

    @Serializable
    @SerialName("approval")
    data class Approval(val approvalId: String, val decision: ApprovalDecision) : Request

    @Serializable
    @SerialName("mode")
    data class SetMode(val mode: PermissionMode) : Request

    /** The model for the turns from now on; null for the agent's own choice. */
    @Serializable
    @SerialName("model")
    data class SetModel(val model: String?) : Request

    /**
     * Stop the turn of a thread this terminal is not attached to. The agent is asked first and
     * its process is ended only if it does not stop in a moment.
     */
    @Serializable
    @SerialName("stop_thread")
    data class StopThread(val id: String) : Request

    /** Stop every thread and exit. */
    @Serializable
    @SerialName("shutdown")
    data object Shutdown : Request
}

@Serializable
sealed interface Reply {
    @Serializable
    @SerialName("status")
    data class Status(val version: String, val threads: List<ThreadState>) : Reply

    /** Answers [Request.Attach]. If a turn is running, what it has done so far follows. */
    @Serializable
    @SerialName("attached")
    data class Attached(val thread: ThreadInfo, val turnActive: Boolean) : Reply

    /** [echo] marks a prompt this terminal did not type itself, so it has to show it. */
    @Serializable
    @SerialName("event")
    data class Event(val event: ThreadEvent, val echo: Boolean = false) : Reply

    /** The turn is over and so is the work after it; the thread takes the next prompt. */
    @Serializable
    @SerialName("settled")
    data class Settled(val status: TurnStatus) : Reply

    @Serializable
    @SerialName("stopped")
    data object Stopped : Reply

    /** The request was not carried out. */
    @Serializable
    @SerialName("refused")
    data class Refused(val message: String) : Reply
}

/**
 * The running turn so far, for a terminal that attaches in the middle of it. Streamed pieces
 * are kept only until the whole message they belong to arrives.
 */
class TurnReplay {
    private val kept = ArrayList<ThreadEvent>()

    val events: List<ThreadEvent> get() = kept

    fun add(event: ThreadEvent) {
        when (event) {
            is ThreadEvent.AssistantMessage -> kept.removeAll { it is ThreadEvent.AssistantDelta && it.itemId == event.itemId }
            is ThreadEvent.Reasoning -> kept.removeAll { it is ThreadEvent.ReasoningDelta && it.itemId == event.itemId }
            else -> {}
        }
        kept += event
    }

    fun clear() = kept.clear()
}
