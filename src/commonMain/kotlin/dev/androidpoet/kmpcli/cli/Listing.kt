package dev.androidpoet.kmpcli.cli

import dev.androidpoet.kmpcli.model.ThreadInfo
import dev.androidpoet.kmpcli.model.ThreadJson
import dev.androidpoet.kmpcli.model.project
import dev.androidpoet.kmpcli.service.Activity
import kotlinx.serialization.Serializable

/**
 * One thread as `kmpcli ls --json` prints it, for scripts and agents. Its own type, so that the
 * way threads are stored can change without changing what those programs read.
 */
@Serializable
data class ThreadListing(
    val id: String,
    val title: String,
    /** Where the thread was started. */
    val directory: String,
    val agent: String,
    /** As `--mode` takes it. */
    val mode: String,
    /** `closed`, `open`, `running` or `needs_approval`. */
    val state: String,
    /** Milliseconds since 1970. */
    val updatedAt: Long,
)

private fun Activity?.state(): String = when (this) {
    null -> "closed"
    Activity.Idle -> "open"
    Activity.Running -> "running"
    Activity.NeedsApproval -> "needs_approval"
}

/** [threads] as one line of JSON; [activities] has the threads the background service holds. */
fun listingJson(threads: List<ThreadInfo>, activities: Map<String, Activity>): String = ThreadJson.encodeToString(
    threads.map { ThreadListing(it.id, it.title, it.project, it.agent, it.mode.flag, activities[it.id].state(), it.updatedAt) },
)
