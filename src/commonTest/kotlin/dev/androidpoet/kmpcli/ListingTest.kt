package dev.androidpoet.kmpcli

import dev.androidpoet.kmpcli.cli.listingJson
import dev.androidpoet.kmpcli.model.PermissionMode
import dev.androidpoet.kmpcli.model.ThreadInfo
import dev.androidpoet.kmpcli.service.Activity
import kotlin.test.Test
import kotlin.test.assertEquals

class ListingTest {
    @Test
    fun test_listingJson_threadInTheService_hasItsStateAndStartDirectory() {
        val thread =
            ThreadInfo(
                id = "ab12",
                cwd = "/worktrees/ab12",
                title = "fix \"it\"",
                mode = PermissionMode.AutoEdit,
                worktreeOf = "/work",
                createdAt = 1,
                updatedAt = 2,
            )

        val json = listingJson(listOf(thread), mapOf("ab12" to Activity.NeedsApproval))

        assertEquals(
            """[{"id":"ab12","title":"fix \"it\"","directory":"/work","agent":"claude",""" +
                """"mode":"auto-edit","state":"needs_approval","updatedAt":2}]""",
            json,
        )
    }

    @Test
    fun test_listingJson_threadNotInTheService_isClosed() {
        val thread = ThreadInfo(id = "ab12", cwd = "/work", createdAt = 1, updatedAt = 1)

        val json = listingJson(listOf(thread), emptyMap())

        assertEquals(true, json.contains(""""state":"closed""""))
    }

    @Test
    fun test_listingJson_noThreads_isAnEmptyArray() {
        val json = listingJson(emptyList(), emptyMap())

        assertEquals("[]", json)
    }
}
