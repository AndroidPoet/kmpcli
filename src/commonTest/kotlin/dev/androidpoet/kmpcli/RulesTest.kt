package dev.androidpoet.kmpcli

import dev.androidpoet.kmpcli.cli.KMP_RULES
import dev.androidpoet.kmpcli.cli.isKmpBuild
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RulesTest {
    @Test
    fun test_isKmpBuild_versionCatalogWithThePlugin_isTrue() {
        val catalog = """[plugins]\nkotlinMultiplatform = { id = "org.jetbrains.kotlin.multiplatform", version.ref = "kotlin" }"""

        val kmp = isKmpBuild(catalog)

        assertTrue(kmp)
    }

    @Test
    fun test_isKmpBuild_buildFileWithThePluginFunction_isTrue() {
        val build = """plugins { kotlin("multiplatform") version "2.4.21" }"""

        val kmp = isKmpBuild(build)

        assertTrue(kmp)
    }

    @Test
    fun test_isKmpBuild_androidOnlyBuild_isFalse() {
        val build = """plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }"""

        val kmp = isKmpBuild(build)

        assertEquals(false, kmp)
    }

    @Test
    fun test_rules_text_fitsTheWidthOfTheProject() {
        val longest = KMP_RULES.lines().maxOf { it.length }

        assertTrue(longest <= 100, "longest line is $longest")
    }
}
