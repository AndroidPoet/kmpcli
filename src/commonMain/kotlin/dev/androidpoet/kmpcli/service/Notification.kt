package dev.androidpoet.kmpcli.service

import dev.androidpoet.kmpcli.model.ThreadInfo

/** Why a thread nobody is watching wants its user back. */
enum class Attention(val word: String, val sentence: String) {
    Finished("finished", "finished its turn"),
    Failed("failed", "failed"),
    NeedsApproval("needs_approval", "needs your approval"),
}

const val NOTIFY_VARIABLE = "KMPCLI_NOTIFY"

private const val NOTIFY_OFF = "off"

// The texts are arguments of the script, never part of it, so a title cannot change what it does.
private val MAC_NOTIFICATION =
    listOf(
        "osascript",
        "-e",
        "on run argv",
        "-e",
        "display notification (item 1 of argv) with title (item 2 of argv)",
        "-e",
        "end run",
    )

/**
 * The command that tells the user about [thread], or null if they asked not to be told.
 * [setting] is what [NOTIFY_VARIABLE] holds: nothing for a macOS notification, `off` for none,
 * or a program that is given the thread's id, [Attention.word] and the thread's title.
 */
fun notifyCommand(setting: String?, thread: ThreadInfo, attention: Attention): List<String>? = when {
    setting.isNullOrEmpty() -> MAC_NOTIFICATION + listOf("${thread.title} (kmpcli -r ${thread.id})", "kmpcli: thread ${attention.sentence}")
    setting == NOTIFY_OFF -> null
    else -> listOf(setting, thread.id, attention.word, thread.title)
}
