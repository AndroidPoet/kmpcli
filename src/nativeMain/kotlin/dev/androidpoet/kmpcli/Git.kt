package dev.androidpoet.kmpcli

import dev.androidpoet.kmpcli.model.DiffStat
import dev.androidpoet.kmpcli.model.parseShortStat

private const val CHECKPOINT_DATE = "2000-01-01T00:00:00Z"

/**
 * Git for one working tree. Checkpoints are commits of the whole working tree — untracked files
 * included — made through a private index, so the user's index, HEAD and branch never move.
 * A ref under `refs/kmpcli/<thread>/` keeps each one from being garbage collected until the
 * thread is deleted.
 */
internal class Git private constructor(private val directory: String, val root: String, private val gitDir: String) {
    companion object {
        /** Null when [directory] is not inside a git repository, or git is not installed. */
        fun at(directory: String): Git? {
            val found =
                try {
                    runCommand("git", "-C", directory, "rev-parse", "--show-toplevel", "--absolute-git-dir", errors = false)
                } catch (error: SpawnError) {
                    return null
                }
            val lines = found.output.trim().lines()
            return if (found.ok && lines.size == 2) Git(directory, lines[0], lines[1]) else null
        }
    }

    private fun git(vararg args: String): CommandResult = runCommand("git", "-C", directory, *args)

    /**
     * For output that is read rather than shown: without what git prints to stderr, where a
     * warning would otherwise end up inside an id or a list of files.
     */
    private fun read(vararg args: String): CommandResult = runCommand("git", "-C", directory, *args, errors = false)

    private fun value(vararg args: String): String? = read(*args).takeIf { it.ok }?.output?.trim()?.takeIf { it.isNotEmpty() }

    /** Records the working tree as it is now and returns the checkpoint's commit id. */
    fun checkpoint(threadId: String): String? {
        val index = "GIT_INDEX_FILE=$gitDir/kmpcli-$threadId.index"
        if (!runCommand("env", index, "git", "-C", directory, "add", "-A").ok) return null
        val tree =
            runCommand("env", index, "git", "-C", directory, "write-tree", errors = false).takeIf { it.ok }?.output?.trim() ?: return null
        val parent = value("rev-parse", "--verify", "-q", "HEAD")?.let { arrayOf("-p", it) } ?: emptyArray()
        // A fixed identity and date make the id depend only on the content and HEAD, so the
        // same state is always the same checkpoint and a turn that changed nothing ends where
        // it began.
        val commit =
            runCommand(
                "env", "GIT_AUTHOR_DATE=$CHECKPOINT_DATE", "GIT_COMMITTER_DATE=$CHECKPOINT_DATE",
                "git", "-C", directory, "-c", "user.name=kmpcli", "-c", "user.email=kmpcli@localhost",
                "commit-tree", tree, *parent, "-m", "kmpcli checkpoint",
                errors = false,
            ).takeIf { it.ok }?.output?.trim() ?: return null
        return commit.takeIf { git("update-ref", ref(threadId, commit), commit).ok }
    }

    fun forgetAll(threadId: String) {
        value("for-each-ref", "--format=%(refname)", "refs/kmpcli/$threadId/")?.lines()?.forEach { git("update-ref", "-d", it) }
        deleteFile("$gitDir/kmpcli-$threadId.index")
    }

    fun stat(from: String, to: String): DiffStat? = parseShortStat(read("diff", "--shortstat", from, to).output)

    fun showDiff(from: String, to: String): Int = runOnTerminal("git", "-C", directory, "diff", from, to)

    /**
     * Puts every file back as it was at [checkpoint]. The state being replaced is checkpointed
     * first and returned, so a restore can itself be undone. Null if that could not be done,
     * in which case nothing was touched.
     */
    fun restore(threadId: String, checkpoint: String): String? {
        val replaced = checkpoint(threadId) ?: return null
        // `git restore` removes only files git tracks; files created since are removed here.
        val created = read("diff", "--name-only", "--diff-filter=A", "-z", checkpoint, replaced)
        if (!created.ok) return null
        created.output.split('\u0000').filter { it.isNotEmpty() }.forEach {
            deleteFile("$root/$it")
            removeEmptyParents(it)
        }
        // A checkpoint without files has nothing to restore, and `git restore` calls that an error.
        if (read("ls-tree", "--name-only", checkpoint).output.isBlank()) return replaced
        return replaced.takeIf { git("restore", "--source=$checkpoint", "--worktree", "--", ":/").ok }
    }

    /** Removes the directories above [path], a file that is gone, as far as they are now empty. */
    private fun removeEmptyParents(path: String) {
        var parent = path.substringBeforeLast('/', "")
        // Only an empty directory can be removed this way, so the first one with content ends it.
        while (parent.isNotEmpty() && removeEmptyDir("$root/$parent")) parent = parent.substringBeforeLast('/', "")
    }

    fun addWorktree(path: String, branch: String): CommandResult = git("worktree", "add", "-b", branch, path, "HEAD")

    fun removeWorktree(path: String, force: Boolean): CommandResult =
        git("worktree", "remove", *(if (force) arrayOf("--force") else emptyArray()), path)

    fun hasChanges(): Boolean = read("status", "--porcelain").output.isNotBlank()

    fun stagedDiff(): String = read("diff", "--cached", "--stat", "--patch").output

    fun branch(): String? = value("symbolic-ref", "--short", "-q", "HEAD")

    fun onTerminal(vararg args: String): Int = runOnTerminal("git", "-C", directory, *args)

    private fun ref(threadId: String, checkpoint: String) = "refs/kmpcli/$threadId/$checkpoint"
}
