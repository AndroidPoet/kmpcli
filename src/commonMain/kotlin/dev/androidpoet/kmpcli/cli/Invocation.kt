package dev.androidpoet.kmpcli.cli

import dev.androidpoet.kmpcli.model.PermissionMode

const val USAGE = """kmpcli — run coding-agent threads from the terminal

Usage:
  kmpcli [options] [prompt]     start a thread in this directory
  kmpcli -c [prompt]            continue the latest thread of this directory
  kmpcli -r <id> [prompt]       resume a thread by id (a unique prefix is enough)
  kmpcli -d [options] <prompt>  run the prompt in the background and return at once
  kmpcli ls [--all] [--json]    list threads of this directory, or of every directory;
                                --json prints them for a program to read
  kmpcli show [id]              print a thread's transcript (default: the latest here)
  kmpcli stop <id>              stop the turn a thread is running
  kmpcli stop --all             stop every thread and the background service
  kmpcli rm <id> [--force]      delete a thread and its worktree
  kmpcli diff [id] [--turn N]   show what a thread changed, or what one turn changed
  kmpcli undo [id] [--turn N]   put the files back as they were before a turn (default: the last)
  kmpcli commit [id] [-m msg]   commit the thread's changes; without -m the message is written for you
  kmpcli pr [id]                commit, push and open a pull request with gh
  kmpcli skill                  print a skill file that teaches another agent to use kmpcli
  kmpcli rules                  print the rules for building a Kotlin Multiplatform app
                                and for writing Compose code
                                (inside a project, with its own checks and what its CI runs)

Options:
  --mode <mode>    supervised (ask before edits and commands, the default),
                   auto-edit (edits allowed, commands ask), full-access (never ask)
  --model <name>   model passed to the agent
  --agent <name>   agent for a new thread: claude (the default), gemini, opencode,
                   or acp:<command> for any other agent that speaks ACP
  -w, --worktree   give the new thread its own git worktree and branch
  -d, --detach     do not wait for the turn; `kmpcli -r <id>` shows it later
  -h, --help       this text
  --version        print the version

With a prompt and a terminal, kmpcli runs the prompt and stays open for the next one.
With piped input it runs the one prompt and exits; approvals are then denied.
A prompt can have several lines: end a line with \ to go on in the next, or paste them.
While a turn runs, Ctrl-C interrupts it. At the prompt, Ctrl-D or /quit exits,
/mode <mode> changes the permission mode, /model <name> the model for the next
turns, /diff shows the thread's changes and
/undo puts the files back as they were before the last turn; /help lists these.

Threads run in a background service that starts by itself and exits when nothing is
open or running, so several can work at once. Ctrl-\ or closing the terminal leaves a
running turn running: `kmpcli -r <id>` shows it again, and `kmpcli ls` marks the threads
that are running or waiting for an approval. A thread nobody is watching sends a
notification when it finishes or needs an approval; KMPCLI_NOTIFY=off turns that off.

In a git repository every turn is checkpointed, which is what diff and undo use.

In a Kotlin Multiplatform or Compose project the agent is given the matching rules
that `kmpcli rules` prints, with every thread; KMPCLI_RULES=off turns that off.
For a new app in an empty directory, KMPCLI_RULES=on gives them before any build file exists."""

/** Words kmpcli starts itself with; they are not for people. */
const val SERVICE_COMMAND = "internal-service"
const val CHECKPOINT_COMMAND = "internal-checkpoint"
const val GUARD_COMMAND = "internal-guard"

sealed interface Target {
    data object New : Target

    data object Latest : Target

    data class Thread(val id: String) : Target
}

sealed interface Invocation {
    data class Chat(
        val target: Target = Target.New,
        val prompt: String? = null,
        val mode: PermissionMode? = null,
        val model: String? = null,
        val agent: String? = null,
        val worktree: Boolean = false,
        /** Hand the prompt to the background service and return without waiting for the turn. */
        val detach: Boolean = false,
    ) : Invocation

    /** [id] is null for every thread, and the background service with them. */
    data class Stop(val id: String?) : Invocation

    /** Run as the background service. */
    data object Service : Invocation

    /**
     * Checkpoint the working tree of the current directory for a thread and print the result:
     * the checkpoint, or what changed since [since] when that is given.
     */
    data class Checkpoint(val threadId: String, val since: String?) : Invocation

    /** Stop the agents of a background service that ended without stopping them. */
    data object Guard : Invocation

    /** [json] is for programs: one line of JSON instead of the table. */
    data class ListThreads(val all: Boolean, val json: Boolean = false) : Invocation

    /** [id] is null for the latest thread of the current directory. */
    data class Show(val id: String?) : Invocation

    data class Remove(val id: String, val force: Boolean = false) : Invocation

    /** [turn] is null for everything the thread changed. */
    data class Diff(val id: String? = null, val turn: Int? = null) : Invocation

    /** [turn] is null for the last turn that changed files. */
    data class Undo(val id: String? = null, val turn: Int? = null) : Invocation

    data class Commit(val id: String? = null, val message: String? = null) : Invocation

    data class PullRequest(val id: String? = null) : Invocation

    data object Help : Invocation

    /** Print the instructions for other agents. */
    data object Skill : Invocation

    /** Print the rules for building a Kotlin Multiplatform app and for writing Compose code. */
    data object Rules : Invocation

    data object Version : Invocation

    data class Invalid(val message: String) : Invocation
}

private val HELP_FLAGS = setOf("-h", "--help")

private val SUBCOMMANDS = setOf("ls", "show", "rm", "stop", "diff", "undo", "commit", "pr", "skill", "rules")

fun parseInvocation(args: List<String>): Invocation = when {
    // `kmpcli ls --help` is a request for help, not a mistake.
    args.firstOrNull() in SUBCOMMANDS && args.getOrNull(1) in HELP_FLAGS -> Invocation.Help
    else -> parseCommand(args)
}

private fun parseCommand(args: List<String>): Invocation = when (args.firstOrNull()) {
    "-h", "--help", "help" -> Invocation.Help
    "--version" -> Invocation.Version
    "ls" -> parseList(args.drop(1))
    "show" -> if (args.size <= 2) Invocation.Show(args.getOrNull(1)) else Invocation.Invalid("usage: kmpcli show [id]")
    "rm" -> parseRemove(args.drop(1))
    "stop" -> parseStop(args.drop(1))
    SERVICE_COMMAND -> Invocation.Service
    GUARD_COMMAND -> Invocation.Guard
    CHECKPOINT_COMMAND -> parseCheckpoint(args.drop(1))
    "diff" -> parseTurnCommand("diff", args.drop(1), Invocation::Diff)
    "undo" -> parseTurnCommand("undo", args.drop(1), Invocation::Undo)
    "commit" -> parseCommit(args.drop(1))
    "skill" -> if (args.size == 1) Invocation.Skill else Invocation.Invalid("usage: kmpcli skill")
    "rules" -> if (args.size == 1) Invocation.Rules else Invocation.Invalid("usage: kmpcli rules")
    "pr" -> if (args.size <= 2) Invocation.PullRequest(args.getOrNull(1)) else Invocation.Invalid("usage: kmpcli pr [id]")
    else -> parseChat(args)
}

private fun parseCheckpoint(args: List<String>): Invocation = when (args.size) {
    1, 2 -> Invocation.Checkpoint(args[0], args.getOrNull(1))
    else -> Invocation.Invalid("usage: kmpcli $CHECKPOINT_COMMAND <thread> [since]")
}

private fun parseList(args: List<String>): Invocation = if (args.distinct().size == args.size &&
    args.all { it == "--all" || it == "--json" }
) {
    Invocation.ListThreads(all = "--all" in args, json = "--json" in args)
} else {
    Invocation.Invalid("usage: kmpcli ls [--all] [--json]")
}

private fun parseStop(args: List<String>): Invocation = when {
    args == listOf("--all") -> Invocation.Stop(null)
    args.size == 1 && !args[0].startsWith("-") -> Invocation.Stop(args[0])
    else -> Invocation.Invalid("usage: kmpcli stop <id> | --all")
}

private fun parseRemove(args: List<String>): Invocation {
    val ids = args - "--force"
    return if (ids.size == 1 && !ids[0].startsWith("-")) {
        Invocation.Remove(ids[0], force = "--force" in args)
    } else {
        Invocation.Invalid("usage: kmpcli rm <id> [--force]")
    }
}

private fun parseTurnCommand(name: String, args: List<String>, build: (String?, Int?) -> Invocation): Invocation {
    val usage = Invocation.Invalid("usage: kmpcli $name [id] [--turn N]")
    val flag = args.indexOf("--turn")
    val turn = if (flag < 0) null else args.getOrNull(flag + 1)?.toIntOrNull()?.takeIf { it > 0 } ?: return usage
    val ids = if (flag < 0) args else args.take(flag) + args.drop(flag + 2)
    return if (ids.size <= 1 && ids.none { it.startsWith("-") }) build(ids.firstOrNull(), turn) else usage
}

private fun parseCommit(args: List<String>): Invocation {
    val usage = Invocation.Invalid("usage: kmpcli commit [id] [-m message]")
    val flag = args.indexOf("-m")
    val message = if (flag < 0) null else args.getOrNull(flag + 1)?.takeIf { it.isNotBlank() } ?: return usage
    val ids = if (flag < 0) args else args.take(flag) + args.drop(flag + 2)
    return if (ids.size <= 1 && ids.none { it.startsWith("-") }) Invocation.Commit(ids.firstOrNull(), message) else usage
}

private fun parseChat(args: List<String>): Invocation {
    var chat = Invocation.Chat()
    val words = mutableListOf<String>()
    var index = 0

    fun value(): String? = args.getOrNull(++index)?.takeUnless { it.startsWith("-") }

    while (index < args.size) {
        when (val arg = args[index]) {
            "-c", "--continue" -> chat = chat.copy(target = Target.Latest)
            "-w", "--worktree" -> chat = chat.copy(worktree = true)
            "-d", "--detach" -> chat = chat.copy(detach = true)
            "-r", "--resume" -> {
                val id = value() ?: return Invocation.Invalid("$arg needs a thread id")
                chat = chat.copy(target = Target.Thread(id))
            }
            "--mode" -> {
                val mode =
                    value()?.let(PermissionMode::fromFlag)
                        ?: return Invocation.Invalid("--mode needs one of: " + PermissionMode.entries.joinToString { it.flag })
                chat = chat.copy(mode = mode)
            }
            "--model" -> chat = chat.copy(model = value() ?: return Invocation.Invalid("--model needs a name"))
            "--agent" -> chat = chat.copy(agent = value() ?: return Invocation.Invalid("--agent needs a name"))
            // Everything after `--` is prompt text, even if it looks like an option.
            "--" -> {
                words += args.drop(index + 1)
                index = args.size
            }
            else -> if (arg.startsWith("-")) return Invocation.Invalid("unknown option $arg") else words += arg
        }
        index += 1
    }
    if (chat.worktree && chat.target != Target.New) return Invocation.Invalid("--worktree is for a new thread")
    if (chat.agent != null && chat.target != Target.New) return Invocation.Invalid("--agent is for a new thread")
    return chat.copy(prompt = words.joinToString(" ").takeIf { it.isNotBlank() })
}

private val SLASH_COMMAND = Regex("/[a-z-]+")

/**
 * Whether a line typed at the prompt is a command for kmpcli rather than a prompt for the
 * agent. A line that starts with a path, such as `/src/Main.kt has a bug`, is a prompt.
 */
fun isSlashCommand(line: String): Boolean = SLASH_COMMAND.matches(line.trim().substringBefore(' '))

/** A line typed at the prompt that ends with a backslash goes on in the next line. */
fun isContinued(line: String): Boolean = line.endsWith('\\')

/** The prompt that [lines] typed one after the other make up. */
fun joinPromptLines(lines: List<String>): String = lines.joinToString("\n") { it.removeSuffix("\\").trimEnd() }.trim()
