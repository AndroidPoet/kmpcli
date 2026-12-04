package dev.androidpoet.kmpcli

import dev.androidpoet.kmpcli.model.ThreadEvent
import dev.androidpoet.kmpcli.model.ThreadInfo
import dev.androidpoet.kmpcli.model.turnChanges
import dev.androidpoet.kmpcli.service.Activity

private const val MESSAGE_DIFF_LIMIT = 40_000

private const val MESSAGE_PROMPT =
    "Write a git commit message for the diff below. Follow the style of a good open source commit: " +
        "a subject line of at most 72 characters in the imperative mood, then, only if the change needs it, " +
        "a blank line and a short body saying why. Reply with the message only: no quotes, no code fence, " +
        "no trailers.\n\n"

private fun ThreadInfo.git(): Git = Git.at(cwd) ?: throw UserError("$cwd is not in a git repository")

/** Shows what one turn changed, or everything the thread changed up to now. */
internal fun showDiff(store: Store, thread: ThreadInfo, turn: Int?): Int {
    val git = thread.git()
    val changes = store.events(thread.id).turnChanges()
    if (turn != null) {
        val change = changes.lastOrNull { it.first == turn }?.second ?: throw UserError("turn $turn changed no files")
        return git.showDiff(change.before, change.after)
    }
    val first = changes.firstOrNull()?.second ?: throw UserError("this thread has not changed any files")
    val now = git.checkpoint(thread.id) ?: throw UserError("could not read the working tree")
    return git.showDiff(first.before, now)
}

/** Puts the files back as they were before a turn; the latest turn that changed files by default. */
internal fun undo(store: Store, thread: ThreadInfo, turn: Int?) {
    if (store.activities()[thread.id].let { it != null && it != Activity.Idle }) {
        throw UserError("${thread.id} is running a turn; undo when it has finished, or stop it with `kmpcli stop ${thread.id}`")
    }
    val git = thread.git()
    val changes = store.events(thread.id).turnChanges()
    val (number, change) =
        (if (turn == null) changes.lastOrNull() else changes.lastOrNull { it.first == turn })
            ?: throw UserError(if (turn == null) "this thread has not changed any files" else "turn $turn changed no files")
    val replaced = git.restore(thread.id, change.before) ?: throw UserError("could not put the files back")
    store.append(thread.id, ThreadEvent.Notice("files put back as they were before turn $number"))
    println("The files are as they were before turn $number. The agent still remembers what it did.")
    println("To get the undone state back: git restore --source=${replaced.take(12)} --worktree -- :/")
}

/** Commits everything in the thread's working tree. Returns git's exit code. */
internal fun commit(thread: ThreadInfo, message: String?, agentProgram: String): Int {
    val git = thread.git()
    if (!git.hasChanges()) throw UserError("nothing to commit in ${thread.cwd}")
    if (git.onTerminal("add", "-A") != 0) return 1
    return git.onTerminal("commit", "-m", message ?: writeMessage(git, agentProgram))
}

private fun writeMessage(git: Git, agentProgram: String): String {
    val diff = git.stagedDiff().take(MESSAGE_DIFF_LIMIT)
    val model = env("KMPCLI_TEXT_MODEL") ?: "haiku"
    val written = runCommand(agentProgram, "-p", "--model", model, MESSAGE_PROMPT + diff, errors = false)
    return written.output.trim().takeIf { written.ok && it.isNotEmpty() }
        ?: throw UserError("could not write a commit message; the changes are staged, commit them with `kmpcli commit -m <message>`")
}

/** Commits what is uncommitted, pushes the branch and opens a pull request with gh. */
internal fun pullRequest(thread: ThreadInfo, agentProgram: String): Int {
    val git = thread.git()
    val branch = git.branch() ?: throw UserError("${thread.cwd} is not on a branch")
    if (git.hasChanges()) commit(thread, null, agentProgram).let { if (it != 0) return it }
    git.onTerminal("push", "-u", "origin", branch).let { if (it != 0) return it }
    return runOnTerminal("gh", "pr", "create", "--fill", "--head", branch)
}
