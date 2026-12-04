package dev.androidpoet.kmpcli.terminal

import dev.androidpoet.kmpcli.model.ApprovalDecision
import dev.androidpoet.kmpcli.model.ThreadEvent
import dev.androidpoet.kmpcli.model.ToolKind
import dev.androidpoet.kmpcli.model.TurnStatus
import dev.androidpoet.kmpcli.model.Usage
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private const val PREVIEW_LINES = 12
private const val FAILURE_LINES = 6

/** ANSI styling, or none when the output is not a terminal. */
class Style(val enabled: Boolean) {
    fun dim(text: String) = wrap("2", text)

    fun bold(text: String) = wrap("1", text)

    fun green(text: String) = wrap("32", text)

    fun red(text: String) = wrap("31", text)

    fun yellow(text: String) = wrap("33", text)

    fun cyan(text: String) = wrap("36", text)

    private fun wrap(code: String, text: String) = if (enabled && text.isNotEmpty()) "\u001B[${code}m$text\u001B[0m" else text
}

/**
 * Renders a thread's events as terminal text, one event at a time, so the same code prints a
 * live stream and a stored log. Stateful only about what is mid-line on screen.
 */
class Transcript(
    private val style: Style,
    /** A prompt typed here is already on screen; a replayed one, or one typed elsewhere, is not. */
    var echoUser: Boolean,
    /** Paths under this directory are shown relative to it. */
    private val cwd: String = "",
) {
    /** The item whose deltas are being printed, with the cursor left at the end of its text. */
    private var streaming: String? = null
    private var endsWithNewline = true
    private val streamed = HashSet<String>()

    /** For the message being printed; closed whenever that message is. */
    private val markdown = Markdown(style)
    private val toolTitles = HashMap<String, String>()

    /** A turn has ended, and the blank line after it waits for the line saying what it changed. */
    private var gapOwed = false

    fun render(event: ThreadEvent): String = (if (event is ThreadEvent.Changes) "" else gap()) + body(event)

    /** The blank line that closes a finished turn, once nothing more of the turn is coming. */
    fun gap(): String = if (gapOwed) "\n".also { gapOwed = false } else ""

    private fun body(event: ThreadEvent): String = when (event) {
        is ThreadEvent.UserMessage -> if (echoUser) block(style.bold("› ") + event.text + "\n") else ""
        is ThreadEvent.AssistantDelta -> delta(event.itemId, event.text, markdown::feed)
        is ThreadEvent.ReasoningDelta -> delta(event.itemId, event.text, style::dim)
        is ThreadEvent.AssistantMessage -> final(event.itemId, event.text) { markdown.feed(it) + markdown.flush() }
        is ThreadEvent.Reasoning -> final(event.itemId, event.text, style::dim)
        is ThreadEvent.ToolStarted -> {
            val title = short(event.title)
            toolTitles[event.itemId] = title
            block(
                "  ${style.cyan(event.kind.label.padEnd(5))} $title\n" +
                    preview(event.kind, event.input).joinToString("") { "$it\n" },
            )
        }
        is ThreadEvent.ToolCompleted ->
            if (event.ok) {
                ""
            } else {
                val lines = event.output.trim().lines().filter { it.isNotBlank() }
                block(
                    "  ${style.red("failed")} ${toolTitles[event.itemId].orEmpty()}\n" +
                        capped(lines, FAILURE_LINES).joinToString("") { "        ${style.dim(it)}\n" },
                )
            }
        is ThreadEvent.ApprovalRequested ->
            block("  ${style.yellow("allow")} ${event.kind.label} ${short(event.title)} ?\n")
        is ThreadEvent.ApprovalResolved ->
            block("  ${style.dim(decisionLabel(event.decision))}\n")
        is ThreadEvent.TurnCompleted -> block(turnLine(event) + "\n").also { gapOwed = true }
        is ThreadEvent.Changes ->
            block(
                style.dim("changed ${event.files} ${if (event.files == 1) "file" else "files"} ") +
                    style.green("+${event.insertions}") + " " + style.red("-${event.deletions}") + "\n",
            )
        is ThreadEvent.Notice -> block("${style.yellow("!")} ${event.text}\n")
    }

    private fun delta(itemId: String, raw: String, styled: (String) -> String): String {
        if (raw.isEmpty()) return ""
        // The message before this one is closed before any of this one is styled.
        val lead = if (streaming == itemId) "" else closeStream()
        streaming = itemId
        streamed += itemId
        endsWithNewline = raw.endsWith('\n')
        return lead + styled(raw)
    }

    private fun final(itemId: String, raw: String, styled: (String) -> String): String = when {
        itemId !in streamed -> closeStream() + styled(raw) + if (raw.endsWith('\n')) "" else "\n"
        streaming == itemId -> closeStream()
        else -> ""
    }

    private fun short(title: String): String = if (cwd.isNotEmpty()) title.removePrefix("$cwd/") else title

    /** Text that starts on its own line. */
    private fun block(text: String): String = closeStream() + text

    private fun closeStream(): String {
        val newline = if (streaming != null && !endsWithNewline) "\n" else ""
        streaming = null
        endsWithNewline = true
        return markdown.flush() + newline
    }

    private fun preview(kind: ToolKind, input: JsonElement): List<String> {
        val fields = input as? JsonObject ?: return emptyList()
        val lines =
            when (kind) {
                ToolKind.Edit ->
                    fields.text("old_string")?.lines().orEmpty().map { style.red("- $it") } +
                        (fields.text("new_string") ?: fields.text("content"))
                            ?.trimEnd('\n')?.lines().orEmpty().map { style.green("+ $it") }
                // The title already shows the first line of the command.
                ToolKind.Command -> fields.text("command")?.lines().orEmpty().drop(1).map { style.dim(it) }
                else -> emptyList()
            }
        return capped(lines, PREVIEW_LINES).map { "        $it" }
    }

    private fun capped(lines: List<String>, limit: Int): List<String> =
        if (lines.size <= limit) lines else lines.take(limit) + style.dim("… ${lines.size - limit} more lines")

    private fun turnLine(event: ThreadEvent.TurnCompleted): String = when (event.status) {
        TurnStatus.Completed -> style.dim(listOfNotNull("done", event.usage?.let(::usageLabel)).joinToString(" · "))
        TurnStatus.Interrupted -> style.yellow("interrupted")
        TurnStatus.Failed -> style.red("failed") + event.error?.let { ": $it" }.orEmpty()
    }
}

private fun decisionLabel(decision: ApprovalDecision): String = when (decision) {
    ApprovalDecision.Allow -> "allowed"
    ApprovalDecision.AllowSession -> "allowed for this session"
    ApprovalDecision.Deny -> "denied"
    ApprovalDecision.Cancelled -> "cancelled"
}

private fun usageLabel(usage: Usage): String = listOfNotNull(
    "${compact(usage.inputTokens)} in",
    "${compact(usage.outputTokens)} out",
    usage.costUsd?.let { "$" + cents(it) },
).joinToString(" · ")

internal fun compact(count: Long): String = if (count < 1000) count.toString() else "${count / 1000}.${count % 1000 / 100}k"

/** Dollars with two decimals, without `String.format`, which common Kotlin lacks. */
private fun cents(dollars: Double): String {
    val cents = (dollars * 100 + 0.5).toLong()
    return "${cents / 100}.${(cents % 100).toString().padStart(2, '0')}"
}

private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
