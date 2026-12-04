package dev.androidpoet.kmpcli

import dev.androidpoet.kmpcli.cli.Invocation
import dev.androidpoet.kmpcli.cli.SKILL
import dev.androidpoet.kmpcli.cli.Target
import dev.androidpoet.kmpcli.cli.isContinued
import dev.androidpoet.kmpcli.cli.isSlashCommand
import dev.androidpoet.kmpcli.cli.joinPromptLines
import dev.androidpoet.kmpcli.cli.parseInvocation
import dev.androidpoet.kmpcli.model.PermissionMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class InvocationTest {
    private fun parse(line: String) = parseInvocation(line.split(' ').filter { it.isNotEmpty() })

    @Test
    fun test_parse_noArguments_startsANewThreadWithoutAPrompt() {
        assertEquals(Invocation.Chat(), parse(""))
    }

    @Test
    fun test_parse_words_joinsThemIntoThePrompt() {
        assertEquals(Invocation.Chat(prompt = "fix the tests"), parse("fix the tests"))
    }

    @Test
    fun test_parse_continueWithOptions_setsTargetModeAndModel() {
        val invocation = parse("-c --mode full-access --model opus go on")

        assertEquals(Invocation.Chat(Target.Latest, "go on", PermissionMode.FullAccess, "opus"), invocation)
    }

    @Test
    fun test_parse_resume_takesTheThreadId() {
        assertEquals(Invocation.Chat(Target.Thread("ab12")), parse("-r ab12"))
    }

    @Test
    fun test_parse_resumeWithoutId_isInvalid() {
        assertIs<Invocation.Invalid>(parse("-r"))
    }

    @Test
    fun test_parse_unknownMode_isInvalidAndListsTheModes() {
        val invocation = parse("--mode yolo")

        assertEquals(Invocation.Invalid("--mode needs one of: supervised, auto-edit, full-access"), invocation)
    }

    @Test
    fun test_parse_unknownOption_isInvalid() {
        assertEquals(Invocation.Invalid("unknown option --fast"), parse("--fast go"))
    }

    @Test
    fun test_parse_doubleDash_treatsTheRestAsPromptText() {
        assertEquals(Invocation.Chat(prompt = "--help me"), parse("-- --help me"))
    }

    @Test
    fun test_parse_helpAskedOfASubcommand_isHelp() {
        assertEquals(Invocation.Help, parse("ls --help"))
        assertEquals(Invocation.Help, parse("stop -h"))
        assertEquals(Invocation.Help, parse("commit --help"))
    }

    @Test
    fun test_isSlashCommand_commandWord_isACommand() {
        assertTrue(isSlashCommand("/mode full-access"))
        assertTrue(isSlashCommand("/dif"))
    }

    @Test
    fun test_isSlashCommand_lineStartingWithAPath_isAPrompt() {
        assertFalse(isSlashCommand("/src/Main.kt has a bug"))
        assertFalse(isSlashCommand("/etc/hosts"))
        assertFalse(isSlashCommand("fix /mode"))
    }

    @Test
    fun test_joinPromptLines_linesEndingWithABackslash_becomeOnePromptOfSeveralLines() {
        val lines = listOf("fix this: \\", "  first\\", "second")

        val prompt = joinPromptLines(lines)

        assertTrue(isContinued(lines[0]))
        assertFalse(isContinued(lines[2]))
        assertEquals("fix this:\n  first\nsecond", prompt)
    }

    @Test
    fun test_skill_everyCommandItNames_isOneTheParserKnows() {
        val commands = Regex("""^ {4}kmpcli (.*?)(?: {2,}.*)?$""", RegexOption.MULTILINE).findAll(SKILL).map { it.groupValues[1] }.toList()

        val parsed = commands.map { parse(it.replace(" </dev/null", "").replace("\"<prompt>\"", "task").replace("<id>", "ab12")) }

        assertTrue(commands.size >= 9)
        assertEquals(emptyList(), parsed.filterIsInstance<Invocation.Invalid>())
        assertEquals(Invocation.Skill, parse("skill"))
    }

    @Test
    fun test_parse_rules_printsTheRules() {
        val invocation = parse("rules")

        assertEquals(Invocation.Rules, invocation)
    }

    @Test
    fun test_parse_subcommands_areRecognised() {
        assertEquals(Invocation.ListThreads(all = false), parse("ls"))
        assertEquals(Invocation.ListThreads(all = true), parse("ls --all"))
        assertEquals(Invocation.ListThreads(all = true, json = true), parse("ls --json --all"))
        assertEquals(Invocation.Invalid("usage: kmpcli ls [--all] [--json]"), parse("ls --all --all"))
        assertEquals(Invocation.Show(null), parse("show"))
        assertEquals(Invocation.Show("ab"), parse("show ab"))
        assertEquals(Invocation.Remove("ab"), parse("rm ab"))
        assertEquals(Invocation.Help, parse("--help"))
        assertEquals(Invocation.Version, parse("--version"))
    }

    @Test
    fun test_parse_worktree_marksTheNewThread() {
        assertEquals(Invocation.Chat(prompt = "go", worktree = true), parse("-w go"))
    }

    @Test
    fun test_parse_worktreeOnAnExistingThread_isInvalid() {
        assertEquals(Invocation.Invalid("--worktree is for a new thread"), parse("-c -w"))
    }

    @Test
    fun test_parse_diffAndUndo_takeAnOptionalIdAndTurnInAnyOrder() {
        assertEquals(Invocation.Diff(), parse("diff"))
        assertEquals(Invocation.Diff("ab", 2), parse("diff ab --turn 2"))
        assertEquals(Invocation.Undo("ab", 2), parse("undo --turn 2 ab"))
        assertEquals(Invocation.Undo(turn = 1), parse("undo --turn 1"))
    }

    @Test
    fun test_parse_turnThatIsNotAPositiveNumber_isInvalid() {
        assertIs<Invocation.Invalid>(parse("diff --turn 0"))
        assertIs<Invocation.Invalid>(parse("undo --turn x"))
        assertIs<Invocation.Invalid>(parse("diff --turn"))
    }

    @Test
    fun test_parse_commit_keepsTheMessageAsOneArgument() {
        val invocation = parseInvocation(listOf("commit", "ab", "-m", "Fix the parser"))

        assertEquals(Invocation.Commit("ab", "Fix the parser"), invocation)
        assertEquals(Invocation.Commit(), parse("commit"))
        assertIs<Invocation.Invalid>(parse("commit -m"))
    }

    @Test
    fun test_parse_prAndForcedRm_areRecognised() {
        assertEquals(Invocation.PullRequest("ab"), parse("pr ab"))
        assertEquals(Invocation.Remove("ab", force = true), parse("rm --force ab"))
    }

    @Test
    fun test_parse_rmWithoutId_isInvalid() {
        assertIs<Invocation.Invalid>(parse("rm"))
    }

    @Test
    fun test_parse_agentOption_choosesTheAgentOfANewThread() {
        val invocation = parseInvocation(listOf("--agent", "gemini", "hello"))

        assertEquals(Invocation.Chat(prompt = "hello", agent = "gemini"), invocation)
    }

    @Test
    fun test_parse_agentOptionWhenResuming_isInvalid() {
        val invocation = parseInvocation(listOf("-c", "--agent", "gemini"))

        assertIs<Invocation.Invalid>(invocation)
    }

    @Test
    fun test_parse_detachWithAPrompt_isAChatThatDoesNotWait() {
        val invocation = parseInvocation(listOf("-d", "-c", "run", "the", "tests"))

        assertEquals(Invocation.Chat(target = Target.Latest, prompt = "run the tests", detach = true), invocation)
    }

    @Test
    fun test_parse_stop_takesOneThreadOrAll() {
        val one = parseInvocation(listOf("stop", "59c7"))
        val all = parseInvocation(listOf("stop", "--all"))
        val neither = parseInvocation(listOf("stop"))

        assertEquals(Invocation.Stop("59c7"), one)
        assertEquals(Invocation.Stop(null), all)
        assertIs<Invocation.Invalid>(neither)
    }

    @Test
    fun test_parse_internalCommands_areTheServiceAndTheCheckpoint() {
        val service = parseInvocation(listOf("internal-service"))
        val guard = parseInvocation(listOf("internal-guard"))
        val first = parseInvocation(listOf("internal-checkpoint", "59c7ab12"))
        val later = parseInvocation(listOf("internal-checkpoint", "59c7ab12", "abc123"))

        assertEquals(Invocation.Service, service)
        assertEquals(Invocation.Guard, guard)
        assertEquals(Invocation.Checkpoint("59c7ab12", since = null), first)
        assertEquals(Invocation.Checkpoint("59c7ab12", since = "abc123"), later)
    }
}
