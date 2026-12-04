package dev.androidpoet.kmpcli

import dev.androidpoet.kmpcli.terminal.Markdown
import dev.androidpoet.kmpcli.terminal.Style
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

private const val RESET = "\u001B[0m"
private const val BOLD = "\u001B[1m"
private const val DIM = "\u001B[2m"
private const val CYAN = "\u001B[36m"

class MarkdownTest {
    private fun render(vararg pieces: String, colour: Boolean = true): String {
        val markdown = Markdown(Style(colour))
        return pieces.joinToString("") { markdown.feed(it) } + markdown.flush()
    }

    @Test
    fun test_feed_boldSplitAcrossPieces_isBoldWithoutItsMarkers() {
        val text = render("a *", "*bo", "ld*", "* c")

        assertEquals("a $RESET${BOLD}bold$RESET c", text)
    }

    @Test
    fun test_feed_inlineCode_isColouredAndKeepsWhatIsInside() {
        val text = render("use `a **b**` now")

        assertEquals("use $RESET${CYAN}a **b**$RESET now", text)
    }

    @Test
    fun test_feed_heading_isBoldUntilTheEndOfItsLine() {
        val text = render("## Ti", "tle\nbody")

        assertEquals("${BOLD}Title$RESET\nbody", text)
    }

    @Test
    fun test_feed_fencedCode_isLeftAsWrittenBetweenDimFences() {
        val text = render("``", "`kt\nval a = **1** # x\n```\nafter")

        assertEquals("$DIM```kt$RESET\nval a = **1** # x\n$DIM```$RESET\nafter", text)
    }

    @Test
    fun test_flush_fenceThatEndsTheMessage_isShown() {
        val text = render("```\ncode\n```")

        assertEquals("$DIM```$RESET\ncode\n$DIM```$RESET", text)
    }

    @Test
    fun test_feed_singleStarsAndHashes_areOrdinaryText() {
        val text = render("2 * 3, a*b, #tag, C#\n* item")

        assertEquals("2 * 3, a*b, #tag, C#\n* item", text)
    }

    @Test
    fun test_feed_twoStarsThatBeginNoWord_areOrdinaryText() {
        val text = render("see src/**/*.kt and a ** b")

        assertEquals("see src/**/*.kt and a ** b", text)
    }

    @Test
    fun test_feed_boldNeverClosed_endsWithItsLine() {
        val text = render("**oops\nnext")

        assertEquals("$RESET${BOLD}oops$RESET\nnext", text)
    }

    @Test
    fun test_feed_howeverTheTextIsCutIntoPieces_theResultIsTheSame() {
        val message =
            "# Plan\n\nUse **bold**, `code` and src/**/*.kt, 2 * 3.\n   ## Indented\n```kotlin\nval a = **1** // `x`\n```\n" +
                "* item with **strong `mixed`** text\n**never closed\n``\n`also open\n   ```\ntail\n```"
        val whole = render(message)
        val random = Random(7)

        val cut = List(200) { generateSequence { random.nextInt(1, 6) }.take(message.length) }
            .map { sizes -> render(*message.chunkedBy(sizes).toTypedArray()) }

        assertEquals(emptyList(), cut.filter { it != whole })
    }

    @Test
    fun test_feed_withoutStyling_passesTheTextThrough() {
        val text = render("# T\n**b** `c`", colour = false)

        assertEquals("# T\n**b** `c`", text)
    }
}

/** This text in pieces of the given sizes, as far as it reaches. */
private fun String.chunkedBy(sizes: Sequence<Int>): List<String> {
    val pieces = ArrayList<String>()
    var start = 0
    for (size in sizes) {
        if (start >= length) break
        pieces += substring(start, minOf(length, start + size))
        start += size
    }
    return pieces
}
