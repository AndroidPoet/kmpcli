package dev.androidpoet.kmpcli.terminal

private const val RESET = "\u001B[0m"
private const val BOLD = "\u001B[1m"
private const val DIM = "\u001B[2m"
private const val CYAN = "\u001B[36m"
private const val FENCE = "```"

/** What a line may begin with that decides how the whole line is shown: a fence or a heading. */
private const val OPENS_A_WORD = "\"'`([_"

private val LINE_MARKER = Regex(" {0,3}(`{1,3}|#{1,6})?")

/**
 * Styles the Markdown an agent writes, as it arrives: text comes in pieces of any size and each
 * piece is shown at once, so only a character that cannot be judged yet is kept back. Headings
 * and `**bold**` are bold, `code` is coloured, fenced code is left exactly as written. Anything
 * else — lists, links, emphasis — is already readable and is not touched.
 *
 * Without styling the text passes through unchanged, so a script reads what the agent wrote.
 */
class Markdown(private val style: Style) {
    private var lineStart = true

    /** The beginning of a line that may still turn out to be a fence or a heading. */
    private val held = StringBuilder()
    private var inFence = false
    private var fenceLine = false
    private var heading = false
    private var bold = false
    private var code = false

    /** A `*` that is half of `**` if another follows. */
    private var star = false

    /** A `**` that begins bold text if a word follows; in `src/**/x` it is just two stars. */
    private var opening = false

    fun feed(text: String): String {
        if (!style.enabled) return text
        val out = StringBuilder()
        text.forEach { take(it, out) }
        return out.toString()
    }

    /** The end of the message: what was kept back, and every style closed. */
    fun flush(): String {
        if (!style.enabled) return ""
        val out = StringBuilder()
        if (held.trim() == FENCE) out.append(DIM + FENCE + RESET) else release(out)
        closeLine(out)
        held.clear()
        lineStart = true
        inFence = false
        return out.toString()
    }

    private fun take(char: Char, out: StringBuilder) {
        if (lineStart) {
            if (LINE_MARKER.matches(held.toString() + char)) {
                held.append(char)
                return
            }
            val marker = held.trim()
            when {
                marker == FENCE -> {
                    held.clear()
                    lineStart = false
                    inFence = !inFence
                    fenceLine = true
                    out.append(DIM + FENCE)
                }
                marker.startsWith('#') && char == ' ' && !inFence -> {
                    held.clear()
                    lineStart = false
                    heading = true
                    out.append(BOLD)
                    return
                }
                else -> release(out)
            }
        }
        inline(char, out)
    }

    /** What was kept back is ordinary text after all. */
    private fun release(out: StringBuilder) {
        val text = held.toString()
        held.clear()
        lineStart = false
        text.forEach { inline(it, out) }
    }

    private fun inline(char: Char, out: StringBuilder) {
        if (opening) {
            opening = false
            if (char.isLetterOrDigit() || char in OPENS_A_WORD) {
                bold = true
                out.append(restyle())
            } else {
                out.append("**")
            }
        }
        when {
            char == '\n' -> {
                closeLine(out)
                out.append('\n')
                lineStart = true
            }
            fenceLine || inFence -> out.append(char)
            char == '`' -> {
                releaseStar(out)
                code = !code
                out.append(restyle())
            }
            code -> out.append(char)
            char == '*' ->
                if (star && bold) {
                    star = false
                    bold = false
                    out.append(restyle())
                } else if (star) {
                    star = false
                    opening = true
                } else {
                    star = true
                }
            else -> {
                releaseStar(out)
                out.append(char)
            }
        }
    }

    private fun releaseStar(out: StringBuilder) {
        if (star) out.append('*')
        star = false
    }

    /** No style outlives its line, so one unclosed marker cannot colour the rest of a message. */
    private fun closeLine(out: StringBuilder) {
        releaseStar(out)
        if (opening) out.append("**")
        opening = false
        if (fenceLine || heading || bold || code) out.append(RESET)
        fenceLine = false
        heading = false
        bold = false
        code = false
    }

    private fun restyle(): String = RESET + (if (bold || heading) BOLD else "") + (if (code) CYAN else "")
}
