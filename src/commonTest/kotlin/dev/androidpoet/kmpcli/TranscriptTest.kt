package dev.androidpoet.kmpcli

import dev.androidpoet.kmpcli.model.ApprovalDecision
import dev.androidpoet.kmpcli.model.ThreadEvent
import dev.androidpoet.kmpcli.model.ToolKind
import dev.androidpoet.kmpcli.model.TurnStatus
import dev.androidpoet.kmpcli.model.Usage
import dev.androidpoet.kmpcli.terminal.Style
import dev.androidpoet.kmpcli.terminal.Transcript
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlin.test.Test
import kotlin.test.assertEquals

class TranscriptTest {
    private fun render(vararg events: ThreadEvent, echoUser: Boolean = false, colour: Boolean = false): String {
        val transcript = Transcript(Style(colour), echoUser)
        return events.joinToString("") { transcript.render(it) }
    }

    @Test
    fun test_render_streamedMessage_printsDeltasOnceAndClosesTheLine() {
        val text =
            render(
                ThreadEvent.AssistantDelta("m:0", "Hel"),
                ThreadEvent.AssistantDelta("m:0", "lo"),
                ThreadEvent.AssistantMessage("m:0", "Hello"),
            )

        assertEquals("Hello\n", text)
    }

    @Test
    fun test_render_messageThatWasNeverStreamed_printsItWhole() {
        val text = render(ThreadEvent.AssistantMessage("m:0", "Hello"))

        assertEquals("Hello\n", text)
    }

    @Test
    fun test_render_toolAfterUnfinishedText_startsOnItsOwnLine() {
        val text =
            render(
                ThreadEvent.AssistantDelta("m:0", "Reading"),
                ThreadEvent.ToolStarted("t1", ToolKind.Read, "/a.txt", JsonNull),
                ThreadEvent.AssistantMessage("m:0", "Reading"),
            )

        assertEquals("Reading\n  read  /a.txt\n", text)
    }

    @Test
    fun test_render_editTool_showsRemovedAndAddedLines() {
        val input = Json.parseToJsonElement("""{"file_path":"/a.kt","old_string":"val a = 1","new_string":"val a = 2\nval b = 3"}""")

        val text = render(ThreadEvent.ToolStarted("t1", ToolKind.Edit, "/a.kt", input))

        assertEquals("  edit  /a.kt\n        - val a = 1\n        + val a = 2\n        + val b = 3\n", text)
    }

    @Test
    fun test_render_longWrite_capsThePreviewAndCountsTheRest() {
        val content = (1..20).joinToString("\\n") { "line $it" }
        val input = Json.parseToJsonElement("""{"file_path":"/a.txt","content":"$content"}""")

        val lines = render(ThreadEvent.ToolStarted("t1", ToolKind.Edit, "/a.txt", input)).trimEnd().lines()

        assertEquals(14, lines.size)
        assertEquals("        … 8 more lines", lines.last())
    }

    @Test
    fun test_render_failedTool_namesItAndShowsItsOutput() {
        val text =
            render(
                ThreadEvent.ToolStarted("t1", ToolKind.Command, "make", JsonNull),
                ThreadEvent.ToolCompleted("t1", ok = false, output = "no rule\n"),
            )

        assertEquals("  run   make\n  failed make\n        no rule\n", text)
    }

    @Test
    fun test_render_successfulTool_printsNothingMore() {
        val text = render(ThreadEvent.ToolCompleted("t1", ok = true, output = "fine"))

        assertEquals("", text)
    }

    @Test
    fun test_render_approvalAndDecision_askThenRecordTheAnswer() {
        val text =
            render(
                ThreadEvent.ApprovalRequested("r1", ToolKind.Edit, "/a.txt"),
                ThreadEvent.ApprovalResolved("r1", ApprovalDecision.Deny),
            )

        assertEquals("  allow edit /a.txt ?\n  denied\n", text)
    }

    @Test
    fun test_render_completedTurn_showsTokensAndCost() {
        val text = render(ThreadEvent.TurnCompleted(TurnStatus.Completed, usage = Usage(12_340, 456, 0.0449)))

        assertEquals("done · 12.3k in · 456 out · $0.04\n", text)
    }

    @Test
    fun test_render_pathUnderTheWorkingDirectory_isShownRelative() {
        val transcript = Transcript(Style(false), echoUser = false, cwd = "/work/app")

        val text =
            transcript.render(ThreadEvent.ToolStarted("t1", ToolKind.Read, "/work/app/src/A.kt", JsonNull)) +
                transcript.render(ThreadEvent.ToolStarted("t2", ToolKind.Read, "/work/application/B.kt", JsonNull))

        assertEquals("  read  src/A.kt\n  read  /work/application/B.kt\n", text)
    }

    @Test
    fun test_render_changes_countsFilesAndLines() {
        val text = render(ThreadEvent.Changes("a", "b", files = 1, insertions = 4, deletions = 2))

        assertEquals("changed 1 file +4 -2\n", text)
    }

    @Test
    fun test_render_changesAfterTheTurnEnded_blankLineComesAfterThemNotBefore() {
        val text =
            render(
                ThreadEvent.TurnCompleted(TurnStatus.Completed),
                ThreadEvent.Changes("a", "b", files = 2, insertions = 1, deletions = 0),
                ThreadEvent.UserMessage("next"),
                echoUser = true,
            )

        assertEquals("done\nchanged 2 files +1 -0\n\n› next\n", text)
    }

    @Test
    fun test_gap_afterATurnEnded_isOneBlankLineOnce() {
        val transcript = Transcript(Style(false), echoUser = false)
        val before = transcript.gap()
        transcript.render(ThreadEvent.TurnCompleted(TurnStatus.Completed))

        val gaps = listOf(transcript.gap(), transcript.gap())

        assertEquals("", before)
        assertEquals(listOf("\n", ""), gaps)
    }

    @Test
    fun test_render_failedTurn_showsTheError() {
        val text = render(ThreadEvent.TurnCompleted(TurnStatus.Failed, error = "boom"))

        assertEquals("failed: boom\n", text)
    }

    @Test
    fun test_render_userMessage_isEchoedOnlyWhenReplaying() {
        val live = render(ThreadEvent.UserMessage("hi"))
        val replayed = render(ThreadEvent.UserMessage("hi"), echoUser = true)

        assertEquals("" to "› hi\n", live to replayed)
    }

    @Test
    fun test_render_withColour_wrapsReasoningInDimCodes() {
        val text = render(ThreadEvent.ReasoningDelta("m:0", "hmm"), colour = true)

        assertEquals("\u001B[2mhmm\u001B[0m", text)
    }
}
