package dev.androidpoet.kmpcli.model

import kotlinx.serialization.json.Json

val ThreadJson = Json { ignoreUnknownKeys = true }

private const val TITLE_LIMIT = 72

/** The directory a thread is listed under: where it was started, even if it works in a worktree. */
val ThreadInfo.project: String get() = worktreeOf ?: cwd

fun List<ThreadInfo>.latestIn(directory: String): ThreadInfo? = filter { it.project == directory }.maxByOrNull { it.updatedAt }

data class DiffStat(val files: Int, val insertions: Int, val deletions: Int)

/** Reads `git diff --shortstat`, e.g. ` 2 files changed, 3 insertions(+), 1 deletion(-)`. Null when nothing changed. */
fun parseShortStat(text: String): DiffStat? {
    fun count(word: String): Int = Regex("""(\d+) $word""").find(text)?.groupValues?.get(1)?.toInt() ?: 0
    return DiffStat(count("file"), count("insertion"), count("deletion")).takeIf { it.files > 0 }
}

/** The file changes of a thread, each with the number of the turn (counted from 1) that made them. */
fun List<ThreadEvent>.turnChanges(): List<Pair<Int, ThreadEvent.Changes>> {
    var turn = 0
    return mapNotNull { event ->
        if (event is ThreadEvent.UserMessage) turn += 1
        (event as? ThreadEvent.Changes)?.let { turn to it }
    }
}

sealed interface ThreadMatch {
    data class Found(val thread: ThreadInfo) : ThreadMatch

    data object None : ThreadMatch

    data class Ambiguous(val ids: List<String>) : ThreadMatch
}

/** Finds a thread by id or by a prefix that only one id starts with. */
fun List<ThreadInfo>.matching(idPrefix: String): ThreadMatch {
    find { it.id == idPrefix }?.let { return ThreadMatch.Found(it) }
    val matches = filter { it.id.startsWith(idPrefix) }
    return when (matches.size) {
        0 -> ThreadMatch.None
        1 -> ThreadMatch.Found(matches.single())
        else -> ThreadMatch.Ambiguous(matches.map { it.id })
    }
}

/** A thread is named after the first line of its first prompt. */
fun titleFor(prompt: String): String {
    val line = prompt.trim().lineSequence().firstOrNull().orEmpty()
    return if (line.length > TITLE_LIMIT) line.take(TITLE_LIMIT) + "…" else line
}

fun age(fromMillis: Long, nowMillis: Long): String {
    val minutes = (nowMillis - fromMillis).coerceAtLeast(0) / 60_000
    return when {
        minutes < 1 -> "now"
        minutes < 60 -> "${minutes}m"
        minutes < 60 * 24 -> "${minutes / 60}h"
        else -> "${minutes / (60 * 24)}d"
    }
}
