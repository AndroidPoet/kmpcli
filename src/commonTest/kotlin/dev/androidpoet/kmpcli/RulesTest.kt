package dev.androidpoet.kmpcli

import dev.androidpoet.kmpcli.cli.COMPOSE_RULES
import dev.androidpoet.kmpcli.cli.KMP_RULES
import dev.androidpoet.kmpcli.cli.ciChecks
import dev.androidpoet.kmpcli.cli.ciCommands
import dev.androidpoet.kmpcli.cli.includedModules
import dev.androidpoet.kmpcli.cli.isComposeBuild
import dev.androidpoet.kmpcli.cli.isKmpBuild
import dev.androidpoet.kmpcli.cli.printedRules
import dev.androidpoet.kmpcli.cli.projectChecks
import dev.androidpoet.kmpcli.cli.projectRules
import dev.androidpoet.kmpcli.cli.threadRules
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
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
    fun test_projectRules_kmpWithoutCompose_givesTheKmpRulesOnly() {
        val buildFiles = listOf("""plugins { kotlin("multiplatform") }""")

        val rules = projectRules(buildFiles)

        assertEquals(KMP_RULES, rules)
    }

    @Test
    fun test_projectRules_kmpWithCompose_givesBothKmpFirst() {
        val buildFiles = listOf("""plugins { kotlin("multiplatform") }""", """compose = { id = "org.jetbrains.compose" }""")

        val rules = projectRules(buildFiles)

        assertEquals(KMP_RULES + "\n\n" + COMPOSE_RULES, rules)
    }

    @Test
    fun test_projectRules_androidComposeApp_givesTheComposeRulesOnly() {
        val buildFiles = listOf("""implementation("androidx.compose.material3:material3")""")

        val rules = projectRules(buildFiles)

        assertEquals(COMPOSE_RULES, rules)
    }

    @Test
    fun test_projectRules_neither_givesNothing() {
        val buildFiles = listOf("""plugins { id("java-library") }""")

        val rules = projectRules(buildFiles)

        assertEquals(null, rules)
    }

    @Test
    fun test_threadRules_onWithNoBuildFiles_givesBothKmpFirst() {
        val buildFiles = emptyList<String>()

        val rules = threadRules("on", buildFiles)

        assertEquals("$KMP_RULES\n\n$COMPOSE_RULES", rules)
    }

    @Test
    fun test_threadRules_offInAKmpProject_givesNothing() {
        val buildFiles = listOf("""plugins { kotlin("multiplatform") }""")

        val rules = threadRules("off", buildFiles)

        assertEquals(null, rules)
    }

    @Test
    fun test_threadRules_unsetInAKmpProject_givesWhatTheBuildCallsFor() {
        val buildFiles = listOf("""plugins { kotlin("multiplatform") }""")

        val rules = threadRules(null, buildFiles)

        assertEquals(KMP_RULES, rules)
    }

    @Test
    fun test_threadRules_kmpProjectWithDetektAndKtlint_endsWithTheirCommands() {
        val buildFiles = listOf(
            """
            kotlinMultiplatform = { id = "org.jetbrains.kotlin.multiplatform" }
            detekt = { id = "io.gitlab.arturbosch.detekt" }
            ktlint = { id = "org.jlleitschuh.gradle.ktlint" }
            """.trimIndent(),
        )

        val rules = threadRules(null, buildFiles)

        val checks = rules.orEmpty().substringAfter("## This project's checks", "")
        assertTrue("./gradlew detekt" in checks && "./gradlew ktlintCheck" in checks)
        assertTrue("Android lint" !in checks)
    }

    @Test
    fun test_threadRules_kmpProjectWithALinter_prefersTheTaskCiRuns() {
        val buildFiles = listOf("""plugins { kotlin("multiplatform"); id("io.gitlab.arturbosch.detekt") }""")

        val rules = threadRules(null, buildFiles)

        val checks = rules.orEmpty().substringAfter("## This project's checks", "")
        assertTrue("run the task CI runs" in checks)
    }

    @Test
    fun test_kmpRules_doneMeans_pointsAtTheCiConfiguration() {
        val done = KMP_RULES.substringAfter("## Done means")

        assertTrue(".github/workflows" in done)
    }

    @Test
    fun test_threadRules_kmpLibraryWithApiValidator_namesApiCheck() {
        val buildFiles = listOf(
            """
            kotlinMultiplatform = { id = "org.jetbrains.kotlin.multiplatform" }
            apiValidator = { id = "org.jetbrains.kotlinx.binary-compatibility-validator" }
            """.trimIndent(),
        )

        val rules = threadRules(null, buildFiles)

        assertTrue("./gradlew apiCheck" in rules.orEmpty().substringAfter("## This project's checks", ""))
    }

    @Test
    fun test_threadRules_kmpLibraryWithBuiltInAbiValidation_namesCheckKotlinAbi() {
        val buildFiles = listOf(
            """
            plugins { kotlin("multiplatform") }
            kotlin { abiValidation() }
            """.trimIndent(),
        )

        val rules = threadRules(null, buildFiles)

        assertTrue("./gradlew checkKotlinAbi" in rules.orEmpty().substringAfter("## This project's checks", ""))
    }

    @Test
    fun test_threadRules_kmpProjectWithKover_namesKoverVerify() {
        val buildFiles = listOf(
            """
            kotlinMultiplatform = { id = "org.jetbrains.kotlin.multiplatform" }
            kover = { id = "org.jetbrains.kotlinx.kover" }
            """.trimIndent(),
        )

        val rules = threadRules(null, buildFiles)

        assertTrue("./gradlew koverVerify" in rules.orEmpty().substringAfter("## This project's checks", ""))
    }

    @Test
    fun test_projectChecks_buildWithScreenshotTests_namesTheTaskThatVerifiesThem() {
        val verifyTaskOf = mapOf(
            "io.github.takahirom.roborazzi" to "./gradlew verifyRoborazziDebug",
            "app.cash.paparazzi" to "./gradlew verifyPaparazziDebug",
            "com.android.compose.screenshot" to "./gradlew validateDebugScreenshotTest",
        )

        val checks = verifyTaskOf.keys.map { plugin -> projectChecks(listOf("plugins { id(\"$plugin\") }")).orEmpty() }

        verifyTaskOf.values.zip(checks).forEach { (task, section) -> assertTrue(task in section, "$task in $section") }
    }

    @Test
    fun test_projectChecks_kmpAndroidLibraryModule_saysLintNeedsTheLintPlugin() {
        val catalog = "android-kmp-library = { id = \"com.android.kotlin.multiplatform.library\", version.ref = \"agp\" }"

        val section = projectChecks(listOf(catalog)).orEmpty()

        assertTrue("`com.android.lint`" in section, section)
        assertFalse("application or library plugin" in section, section)
    }

    @Test
    fun test_projectChecks_dependencyGuard_namesTheCheckAndTheBaselineTask() {
        val build = listOf("plugins { id(\"com.dropbox.dependency-guard\") }")

        val section = projectChecks(build).orEmpty()

        assertTrue("`./gradlew dependencyGuard`" in section, section)
        assertTrue("`dependencyGuardBaseline`" in section, section)
    }

    @Test
    fun test_projectChecks_sortDependencies_namesTheCheckAndTheFix() {
        val build = listOf("plugins { id(\"com.squareup.sort-dependencies\") }")

        val section = projectChecks(build).orEmpty()

        assertTrue("`./gradlew checkSortDependencies` (`sortDependencies`" in section, section)
    }

    @Test
    fun test_projectChecks_licensee_saysNotToAllowTheLicenseItself() {
        val build = listOf("plugins { id(\"app.cash.licensee\") }")

        val section = projectChecks(build).orEmpty()

        assertTrue("`./gradlew licensee`" in section, section)
        assertTrue("do not add the license" in section, section)
    }

    @Test
    fun test_projectChecks_dependencyAnalysis_saysAGreenRunIsNotACleanOne() {
        val build = listOf("plugins { id(\"com.autonomousapps.dependency-analysis\") }")

        val section = projectChecks(build).orEmpty()

        assertTrue("`./gradlew buildHealth` (`:<module>:projectHealth`" in section, section)
        assertTrue("fails only where" in section, section)
    }

    @Test
    fun test_projectChecks_stabilityAnalyzer_namesTheCheckAndItsBaseline() {
        val catalog = "stability = { id = \"com.github.skydoves.compose.stability.analyzer\", version = \"0.7.2\" }"

        val section = projectChecks(listOf(catalog)).orEmpty()

        assertTrue("`./gradlew stabilityCheck`" in section, section)
        assertTrue("`stabilityDump` and say that you did" in section, section)
    }

    @Test
    fun test_projectChecks_detekt_saysThePlainTaskMayCheckNothingInAMultiplatformModule() {
        val build = listOf("plugins { id(\"io.gitlab.arturbosch.detekt\") }")

        val section = projectChecks(build).orEmpty()

        assertTrue("`NO-SOURCE`" in section, section)
        assertTrue("`detektMetadataCommonMain`" in section, section)
    }

    @Test
    fun test_projectChecks_explicitApi_saysInternalComesBeforePublic() {
        val build = listOf("kotlin { explicitApi() }")

        val section = projectChecks(build).orEmpty()

        assertTrue("explicit API mode" in section, section)
        assertTrue("do not answer the error by writing `public`" in section, section)
    }

    @Test
    fun test_projectChecks_compilerSettings_sayTheyHoldPerModule() {
        val build = listOf("kotlin { explicitApi() }", "compilerOptions { allWarningsAsErrors.set(true) }")

        val section = projectChecks(build).orEmpty()

        assertTrue("one library module and not the whole build" in section, section)
        assertTrue("in each module whose build file" in section, section)
    }

    @Test
    fun test_projectChecks_allWarningsAsErrors_saysToCompileEveryTarget() {
        val build = listOf("compilerOptions { allWarningsAsErrors.set(true) }")

        val section = projectChecks(build).orEmpty()

        assertTrue("`./gradlew assemble`" in section, section)
        assertTrue("Do not turn the flag off" in section, section)
    }

    @Test
    fun test_projectChecks_markerInACommentOnly_givesNothing() {
        val build = listOf("kotlin {\n    // explicitApi()\n}", "# detekt = { id = \"io.gitlab.arturbosch.detekt\" }")

        val section = projectChecks(build)

        assertEquals(null, section)
    }

    @Test
    fun test_projectChecks_allWarningsAsErrorsSetToFalse_givesNothing() {
        val build = listOf("compilerOptions { allWarningsAsErrors.set(false) }", "kotlinOptions.allWarningsAsErrors = false")

        val section = projectChecks(build)

        assertEquals(null, section)
    }

    @Test
    fun test_projectChecks_pluginNamedWithApplyFalse_stillBringsItsCheck() {
        val build = listOf("plugins { id(\"io.gitlab.arturbosch.detekt\") version \"1.23.7\" apply false }")

        val section = projectChecks(build).orEmpty()

        assertTrue("`./gradlew detekt`" in section, section)
    }

    @Test
    fun test_isKmpBuild_pluginCommentedOut_isFalse() {
        val build = "plugins {\n    // kotlin(\"multiplatform\")\n    kotlin(\"jvm\") // was kotlin(\"multiplatform\")\n}"

        val kmp = isKmpBuild(build)

        assertFalse(kmp)
    }

    @Test
    fun test_isComposeBuild_markerAfterARepositoryAddress_isTrue() {
        val build = "maven(\"https://maven.pkg.jetbrains.space/public/p/compose/dev\"); id(\"org.jetbrains.compose\")"

        val compose = isComposeBuild(build)

        assertTrue(compose)
    }

    @Test
    fun test_projectChecks_pluginNamedByItsCoordinatesOnly_bringsItsCheck() {
        val conventions = "dependencies {\n    compileOnly(\"org.jlleitschuh.gradle:ktlint-gradle:12.1.0\")\n}"
        val catalog = "kover-plugin = { module = \"org.jetbrains.kotlinx:kover-gradle-plugin\", version.ref = \"kover\" }"

        val section = projectChecks(listOf(conventions, catalog)).orEmpty()

        assertTrue("`./gradlew ktlintCheck`" in section, section)
        assertTrue("`./gradlew koverVerify`" in section, section)
    }

    @Test
    fun test_ciCommands_workflowWithChecksAndARelease_keepsTheChecksOnly() {
        val workflow = """
            jobs:
              check:
                steps:
                  - run: ./gradlew detektAll ktlintCheck --continue
                  - run: |
                      ./gradlew :shared:allTests   # every target
                      ./gradlew publishAllPublicationsToMavenCentral
                  - run: ./gradlew ${'$'}{{ matrix.task }}
                  # - run: ./gradlew lintDebug
        """.trimIndent()

        val commands = ciCommands(listOf(workflow, workflow))

        assertEquals(listOf("./gradlew detektAll ktlintCheck --continue", "./gradlew :shared:allTests"), commands)
    }

    @Test
    fun test_ciCommands_workflowThatRunsAScriptOfTheRepository_keepsItAndNotWhatOnlyNamesAPath() {
        val workflow = """
            steps:
              - uses: ./.github/actions/setup
                with:
                  path: ./build/reports
              - run: ./verify --ios
              - run: gradle check
              - run: ./scripts/deploy.sh
              - run: ./gradlew
        """.trimIndent()

        val commands = ciCommands(listOf(workflow))

        assertEquals(listOf("./verify --ios", "./gradlew check"), commands)
    }

    @Test
    fun test_ciCommands_circleCiAndGitLabConfiguration_giveTheirCommands() {
        val circle = "jobs:\n  build:\n    steps:\n      - run:\n          name: Test\n          command: ./gradlew :shared:allTests"
        val gitlab = "test:\n  script:\n    - ./gradlew detekt\n    - ./gradlew uploadArchives"

        val commands = ciCommands(listOf(circle, gitlab))

        assertEquals(listOf("./gradlew :shared:allTests", "./gradlew detekt"), commands)
    }

    @Test
    fun test_ciCommands_commandOverTwoLines_isOneCommandWithoutTheBuildScan() {
        val workflow = "      - run: |\n          ./gradlew --scan --stacktrace \\\n            assembleDebug"

        val commands = ciCommands(listOf(workflow))

        assertEquals(listOf("./gradlew --stacktrace assembleDebug"), commands)
    }

    @Test
    fun test_ciCommands_whatIsNoCheck_isLeftOut() {
        val workflow = """
            - run: ./gradlew --stacktrace
            - run: ./gradlew :lib:apiDump
            - run: ./gradlew :lib:jvmJar -PVERSION_NAME=${'$'}VERSION
            - run: ./scripts/setup-maven-secrets.sh --auto-renew
            - run: ./gradlew recordPaparazziDebug
            path: |
              ./plugin-dist/
              ./build/report.zip
            - run: ./gradlew :lib:apiCheck
        """.trimIndent()

        val commands = ciCommands(listOf(workflow))

        assertEquals(listOf("./gradlew :lib:apiCheck"), commands)
    }

    @Test
    fun test_ciCommands_checkWhoseNameOnlyLooksLikeShipping_isKept() {
        val workflow = """
            - run: ./gradlew :designsystem:testDebugUnitTest
            - run: ./gradlew validateDebugScreenshotTest
            - run: ./gradlew updateDebugScreenshotTest
            - run: ./gradlew signReleaseBundle
            - run: ./gradlew :app:validateSigningDebug
            - run: ./gradlew :app:testReleaseUnitTest lintRelease
            - run: ./gradlew :app:bundleRelease
        """.trimIndent()

        val commands = ciCommands(listOf(workflow))

        val kept = listOf(
            "./gradlew :designsystem:testDebugUnitTest",
            "./gradlew validateDebugScreenshotTest",
            "./gradlew :app:testReleaseUnitTest lintRelease",
        )
        assertEquals(kept, commands)
    }

    @Test
    fun test_ciCommands_bitriseConfiguration_givesTheTasksOfItsGradleStep() {
        val bitrise = """
            workflows:
              primary:
                steps:
                - gradle-runner@2:
                    inputs:
                    - gradle_task: testDebugUnitTest lintDebug
                - script@1:
                    inputs:
                    - content: |
                        ./gradlew detekt
        """.trimIndent()

        val commands = ciCommands(listOf(bitrise))

        assertEquals(listOf("./gradlew testDebugUnitTest lintDebug", "./gradlew detekt"), commands)
    }

    @Test
    fun test_ciChecks_workflowsWithoutGradle_giveNoSection() {
        val workflow = "jobs:\n  site:\n    steps:\n      - run: npm run build"

        val section = ciChecks(listOf(workflow))

        assertNull(section)
    }

    @Test
    fun test_threadRules_kmpProjectWithAWorkflow_endsWithWhatCiRuns() {
        val build = "plugins { kotlin(\"multiplatform\") }"
        val workflow = "      - run: ./gradlew check"

        val rules = threadRules(null, listOf(build), listOf(workflow)).orEmpty()

        assertTrue("## What CI runs" in rules, rules.takeLast(300))
        assertTrue(rules.endsWith("- `./gradlew check`"), rules.takeLast(300))
    }

    @Test
    fun test_threadRules_workflowInAProjectThatGetsNoRules_givesNothing() {
        val workflow = "      - run: ./gradlew check"

        val rules = threadRules(null, listOf("plugins { java }"), listOf(workflow))

        assertNull(rules)
    }

    @Test
    fun test_projectChecks_detekt2_saysThePlainTaskMayCheckNothingToo() {
        val build = listOf("plugins { id(\"dev.detekt\") }")

        val section = projectChecks(build).orEmpty()

        assertTrue("`NO-SOURCE`" in section, section)
        assertFalse("detektMetadataCommonMain" in section, section)
    }

    @Test
    fun test_projectChecks_serializationInTheCatalog_saysTheModuleAppliesThePlugin() {
        val catalog = "kotlinx-serialization-json = { module = \"org.jetbrains.kotlinx:kotlinx-serialization-json\", version = \"1.9.0\" }"

        val section = projectChecks(listOf(catalog)).orEmpty()

        assertTrue("`kotlin(\"plugin.serialization\")`" in section, section)
        assertTrue("fails when it runs" in section, section)
    }

    @Test
    fun test_projectChecks_koin_saysAMissingDefinitionFailsAtStart() {
        val catalog = "koin-core = { module = \"io.insert-koin:koin-core\", version.ref = \"koin\" }"

        val section = projectChecks(listOf(catalog)).orEmpty()

        assertTrue("fails when the app starts" in section, section)
        assertTrue("`verify()` (`checkModules()` in older code)" in section, section)
        assertTrue("JVM or Android test source set" in section, section)
    }

    @Test
    fun test_projectChecks_checkAndLibrary_putsTheLibraryUnderItsOwnHeading() {
        val build = listOf("plugins { id(\"dev.detekt\") }", "koin = { module = \"io.insert-koin:koin-core\" }")

        val section = projectChecks(build).orEmpty()

        val checks = section.substringAfter("## This project's checks").substringBefore("## What this project's build means")
        val notes = section.substringAfter("## What this project's build means for your change")
        assertTrue("`./gradlew detekt`" in checks && "Koin:" !in checks, checks)
        assertTrue("- Koin:" in notes && "detekt" !in notes, notes)
    }

    @Test
    fun test_projectChecks_libraryOnly_hasNoChecksHeading() {
        val build = listOf("kotlin { explicitApi() }")

        val section = projectChecks(build).orEmpty()

        assertFalse("## This project's checks" in section, section)
        assertTrue(section.startsWith("## What this project's build means for your change"), section)
    }

    @Test
    fun test_projectChecks_ktorClient_saysEachTargetNeedsItsEngine() {
        val catalog = "ktor-client-core = { module = \"io.ktor:ktor-client-core\", version.ref = \"ktor\" }"

        val section = projectChecks(listOf(catalog)).orEmpty()

        assertTrue(section.startsWith("## What this project's build means for your change"), section)
        assertTrue("Darwin on iOS" in section, section)
    }

    @Test
    fun test_projectChecks_kspInAMultiplatformBuild_saysAProcessorIsAddedPerTarget() {
        val build = "plugins { kotlin(\"multiplatform\"); id(\"com.google.devtools.ksp\") }"

        val section = projectChecks(listOf(build)).orEmpty()

        assertTrue(section.startsWith("## What this project's build means for your change"), section)
        assertTrue("`add(\"kspIosArm64\", ...)`" in section, section)
    }

    @Test
    fun test_projectChecks_kspInAnAndroidOnlyBuild_saysNothingOfTargets() {
        val build = "plugins { id(\"com.android.application\"); id(\"com.google.devtools.ksp\") }"

        val section = projectChecks(listOf(build)).orEmpty()

        assertTrue("KSP:" !in section, section)
    }

    @Test
    fun test_projectChecks_coil3WithANetworkArtifact_saysNothingOfCoil() {
        val catalog =
            """
            coil-compose = { module = "io.coil-kt.coil3:coil-compose", version.ref = "coil" }
            coil-network = { module = "io.coil-kt.coil3:coil-network-ktor3", version.ref = "coil" }
            """.trimIndent()

        val section = projectChecks(listOf(catalog)).orEmpty()

        assertTrue("Coil:" !in section, section)
    }

    @Test
    fun test_projectChecks_paging_saysThePagingFlowIsCached() {
        val catalog = "paging-compose = { module = \"app.cash.paging:paging-compose-common\", version.ref = \"paging\" }"

        val section = projectChecks(listOf(catalog)).orEmpty()

        assertTrue("cachedIn(viewModelScope)" in section.substringAfter("## What this project's build means"), section)
    }

    @Test
    fun test_projectChecks_bothPagingGroups_sayItOnce() {
        val catalog =
            """
            paging-common = { module = "androidx.paging:paging-common", version.ref = "paging" }
            paging-compose = { module = "app.cash.paging:paging-compose-common", version.ref = "cashPaging" }
            """.trimIndent()

        val section = projectChecks(listOf(catalog)).orEmpty()

        assertEquals(1, section.split("Paging: end the").size - 1, section)
    }

    @Test
    fun test_projectChecks_sqlDelightDriver_saysForeignKeysAreOffUntilTurnedOn() {
        val catalog = "sqldelight-native = { module = \"app.cash.sqldelight:native-driver\", version.ref = \"sqldelight\" }"

        val section = projectChecks(listOf(catalog)).orEmpty()

        assertTrue("foreignKeyConstraints = true" in section.substringAfter("## What this project's build means"), section)
    }

    @Test
    fun test_projectChecks_sqlDelightPluginAlone_saysNothingOfForeignKeys() {
        val catalog = "sqldelight = { id = \"app.cash.sqldelight\", version.ref = \"sqldelight\" }"

        val section = projectChecks(listOf(catalog)).orEmpty()

        assertTrue("verifySqlDelightMigration" in section && "foreign keys" !in section, section)
    }

    @Test
    fun test_projectChecks_voyager_saysAScreenHoldsOnlyWhatCanBeSaved() {
        val catalog = "voyager-navigator = { module = \"cafe.adriel.voyager:voyager-navigator\", version.ref = \"voyager\" }"

        val section = projectChecks(listOf(catalog)).orEmpty()

        assertTrue("uniqueScreenKey" in section.substringAfter("## What this project's build means"), section)
    }

    @Test
    fun test_projectChecks_navigationCompose_saysWhatARouteMayHold() {
        val catalog = "nav = { module = \"org.jetbrains.androidx.navigation:navigation-compose\", version.ref = \"nav\" }"

        val section = projectChecks(listOf(catalog)).orEmpty()

        assertTrue("could not find any NavType" in section.substringAfter("## What this project's build means"), section)
    }

    @Test
    fun test_projectChecks_navigation3Alone_saysNothingOfNavigationCompose() {
        val catalog = "nav3 = { module = \"org.jetbrains.androidx.navigation3:navigation3-ui\", version.ref = \"nav3\" }"

        val section = projectChecks(listOf("plugins { kotlin(\"multiplatform\") }", catalog)).orEmpty()

        assertTrue("Navigation 3:" in section && "Navigation Compose:" !in section, section)
    }

    @Test
    fun test_projectChecks_hiltPluginAndLibrary_sayOnceWhatNeedsAnEntryPoint() {
        val catalog =
            """
            hilt-android = { module = "com.google.dagger:hilt-android", version.ref = "hilt" }
            hilt = { id = "com.google.dagger.hilt.android", version.ref = "hilt" }
            """.trimIndent()

        val section = projectChecks(listOf(catalog)).orEmpty()

        assertEquals(1, section.split("Hilt: nothing is injected").size - 1, section)
    }

    @Test
    fun test_projectChecks_mobileAds_saysADebugBuildShowsTestAdsOnly() {
        val catalog = "ads = { group = \"com.google.android.gms\", name = \"play-services-ads\", version.ref = \"ads\" }"

        val section = projectChecks(listOf(catalog)).orEmpty()

        assertTrue("setTestDeviceIds" in section.substringAfter("## What this project's build means"), section)
    }

    @Test
    fun test_projectChecks_adsIdentifierAlone_saysNothingOfAdMob() {
        val catalog = "adsId = { module = \"com.google.android.gms:play-services-ads-identifier\", version.ref = \"adsId\" }"

        val section = projectChecks(listOf(catalog)).orEmpty()

        assertTrue("AdMob:" !in section, section)
    }

    @Test
    fun test_projectChecks_playBilling_saysAPurchaseIsAcknowledged() {
        val catalog = "billing-ktx = { group = \"com.android.billingclient\", name = \"billing-ktx\", version.ref = \"billing\" }"

        val section = projectChecks(listOf(catalog)).orEmpty()

        assertTrue("within three days" in section.substringAfter("## What this project's build means"), section)
    }

    @Test
    fun test_projectChecks_datetimeInMultiplatformBuild_saysWhatTheWebNeedsForTimeZones() {
        val catalog = "kotlinx-datetime = { module = \"org.jetbrains.kotlinx:kotlinx-datetime\", version.ref = \"datetime\" }"

        val section = projectChecks(
            listOf("plugins { kotlin(\"multiplatform\") }\nkotlin {\n    wasmJs { browser() }\n}", catalog),
        ).orEmpty()

        assertTrue("@js-joda/timezone" in section.substringAfter("## What this project's build means"), section)
    }

    @Test
    fun test_projectChecks_datetimeWithoutWebTarget_saysNothingOfTheWeb() {
        val catalog = "kotlinx-datetime = { module = \"org.jetbrains.kotlinx:kotlinx-datetime\", version.ref = \"datetime\" }"
        val build = "plugins { kotlin(\"multiplatform\") }\nkotlin {\n    iosArm64()\n    js2()\n    testTask { useKarma { nodejs {} } }\n}"

        val section = projectChecks(listOf(build, catalog)).orEmpty()

        assertTrue("js-joda" !in section, section)
    }

    @Test
    fun test_projectChecks_datetimeWithTimeZonesAdded_saysNothingOfTheWeb() {
        val catalog = "kotlinx-datetime = { module = \"org.jetbrains.kotlinx:kotlinx-datetime\", version.ref = \"datetime\" }"
        val build = "plugins { kotlin(\"multiplatform\") }\nkotlin { js(IR) }\nimplementation(npm(\"@js-joda/timezone\", \"2\"))"

        val section = projectChecks(listOf(build, catalog)).orEmpty()

        assertTrue("on the web" !in section, section)
    }

    @Test
    fun test_projectChecks_purchasesKmp_saysTheIosFrameworkMustMatchBeforeThree() {
        val catalog = "purchases = { module = \"com.revenuecat.purchases:purchases-kmp-core\", version = \"2.2.17+17.26.1\" }"

        val section = projectChecks(listOf("plugins { kotlin(\"multiplatform\") }", catalog)).orEmpty()

        assertTrue("PurchasesHybridCommon" in section && "fails only when iOS links" in section, section)
        assertTrue("run each one" !in section, section)
    }

    @Test
    fun test_projectChecks_revenueCatAndroidSdk_saysNothingOfTheIosFramework() {
        val catalog = "purchases = { module = \"com.revenuecat.purchases:purchases\", version = \"8.20.0\" }"

        val section = projectChecks(listOf("plugins { id(\"com.android.application\") }", catalog)).orEmpty()

        assertTrue("PurchasesHybridCommon" !in section, section)
    }

    @Test
    fun test_projectChecks_composeDesktopWithoutSwing_saysTheMainDispatcherIsMissing() {
        val catalog = "coroutines = { module = \"org.jetbrains.kotlinx:kotlinx-coroutines-core\", version = \"1.10.2\" }"
        val build = "plugins { kotlin(\"multiplatform\") }\nimplementation(compose.desktop.currentOs)"

        val section = projectChecks(listOf(build, catalog)).orEmpty()

        assertTrue("kotlinx-coroutines-swing" in section && "Main dispatcher is missing" in section, section)
        assertTrue("run each one" !in section, section)
    }

    @Test
    fun test_projectChecks_composeDesktopWithSwing_saysNothingOfTheMainDispatcher() {
        val catalog =
            "coroutines = { module = \"org.jetbrains.kotlinx:kotlinx-coroutines-core\", version = \"1.10.2\" }\n" +
                "swing = { module = \"org.jetbrains.kotlinx:kotlinx-coroutines-swing\", version = \"1.10.2\" }"
        val build = "plugins { kotlin(\"multiplatform\") }\nimplementation(compose.desktop.currentOs)"

        val section = projectChecks(listOf(build, catalog)).orEmpty()

        assertTrue("Main dispatcher" !in section, section)
    }

    @Test
    fun test_projectChecks_coroutinesWithoutDesktop_saysNothingOfTheMainDispatcher() {
        val catalog = "coroutines = { module = \"org.jetbrains.kotlinx:kotlinx-coroutines-core\", version = \"1.10.2\" }"

        val section = projectChecks(listOf("plugins { kotlin(\"multiplatform\") }\nkotlin { jvm() }", catalog)).orEmpty()

        assertTrue("Main dispatcher" !in section, section)
    }

    @Test
    fun test_projectChecks_userMessagingPlatform_saysToAskBeforeAnAdIsRequested() {
        val catalog = "ump = { module = \"com.google.android.ump:user-messaging-platform\", version = \"4.0.0\" }"

        val section = projectChecks(listOf("plugins { id(\"com.android.application\") }", catalog)).orEmpty()

        assertTrue("canRequestAds()" in section && "at every app launch" in section, section)
        assertTrue("run each one" !in section, section)
    }

    @Test
    fun test_projectChecks_adsWithoutUserMessagingPlatform_saysNothingOfConsent() {
        val catalog = "ads = { module = \"com.google.android.gms:play-services-ads\", version = \"24.0.0\" }"

        val section = projectChecks(listOf("plugins { id(\"com.android.application\") }", catalog)).orEmpty()

        assertTrue("canRequestAds()" !in section, section)
    }

    @Test
    fun test_projectChecks_materialIconsExtended_saysItIsLargeAndGetsNoUpdates() {
        val catalog = "icons = { module = \"androidx.compose.material:material-icons-extended\", version = \"1.7.8\" }"

        val section = projectChecks(listOf("plugins { id(\"com.android.application\") }", catalog)).orEmpty()

        assertTrue("Material icons:" in section && "isMinifyEnabled = true" in section && "`?attr/`" in section, section)
    }

    @Test
    fun test_projectChecks_materialIconsExtendedByCatalogAndAccessor_saysItOnce() {
        val catalog = "icons = { module = \"org.jetbrains.compose.material:material-icons-extended\", version = \"1.7.3\" }"
        val module = "kotlin { sourceSets { commonMain.dependencies { implementation(compose.materialIconsExtended) } } }"

        val section = projectChecks(listOf(module, catalog)).orEmpty()

        assertEquals(1, section.split("Material icons:").size - 1, section)
    }

    @Test
    fun test_projectChecks_materialIconsCoreOnly_saysNothingOfTheIconSet() {
        val catalog = "icons = { module = \"org.jetbrains.compose.material:material-icons-core\", version = \"1.7.3\" }"

        val section = projectChecks(listOf("plugins { id(\"com.android.application\") }", catalog)).orEmpty()

        assertTrue("Material icons:" !in section, section)
    }

    @Test
    fun test_projectChecks_coreSplashscreen_saysWhereTheCallAndTheThemeGo() {
        val catalog = "splash = { module = \"androidx.core:core-splashscreen\", version = \"1.0.1\" }"

        val section = projectChecks(listOf("plugins { id(\"com.android.application\") }", catalog)).orEmpty()

        assertTrue("Splash screen:" in section && "before `super.onCreate()`" in section, section)
    }

    @Test
    fun test_projectChecks_withoutCoreSplashscreen_saysNothingOfTheSplashScreen() {
        val section = projectChecks(listOf("plugins { id(\"com.android.application\") }")).orEmpty()

        assertTrue("Splash screen:" !in section, section)
    }

    @Test
    fun test_projectChecks_baselineProfilePlugin_saysTheTaskNeedsADevice() {
        val catalog = "baselineprofile = { id = \"androidx.baselineprofile\", version = \"1.4.1\" }"

        val section = projectChecks(listOf("plugins { id(\"com.android.application\") }", catalog)).orEmpty()

        assertTrue("Baseline profile:" in section && "automaticGenerationDuringBuild=false" in section, section)
    }

    @Test
    fun test_projectChecks_profileInstallerWithoutThePlugin_saysNothingOfGeneratingAProfile() {
        val catalog = "profileinstaller = { module = \"androidx.profileinstaller:profileinstaller\", version = \"1.4.1\" }"

        val section = projectChecks(listOf("plugins { id(\"com.android.application\") }", catalog)).orEmpty()

        assertTrue("Baseline profile:" !in section, section)
    }

    @Test
    fun test_projectChecks_firebaseMessaging_saysToRequestTheNotificationPermission() {
        val catalog = "messaging = { module = \"com.google.firebase:firebase-messaging\" }"

        val section = projectChecks(listOf("plugins { id(\"com.android.application\") }", catalog)).orEmpty()

        assertTrue("Notifications:" in section && "`POST_NOTIFICATIONS`" in section, section)
    }

    @Test
    fun test_projectChecks_messagingAndKmpNotifier_saysItOnce() {
        val catalog =
            "messaging = { module = \"com.google.firebase:firebase-messaging\" }\n" +
                "notifier = { module = \"io.github.mirzemehdi:kmpnotifier\", version = \"1.6.0\" }"

        val section = projectChecks(listOf("plugins { id(\"com.android.application\") }", catalog)).orEmpty()

        assertEquals(1, section.split("Notifications:").size - 1, section)
    }

    @Test
    fun test_projectChecks_firebaseAnalyticsOnly_saysNothingOfNotifications() {
        val catalog = "analytics = { module = \"com.google.firebase:firebase-analytics\" }"

        val section = projectChecks(listOf("plugins { id(\"com.android.application\") }", catalog)).orEmpty()

        assertTrue("Notifications:" !in section, section)
    }

    @Test
    fun test_projectChecks_leakCanary_saysToKeepItInDebugBuilds() {
        val catalog = "leakcanary = { module = \"com.squareup.leakcanary:leakcanary-android\", version = \"2.14\" }"

        val section = projectChecks(listOf("plugins { id(\"com.android.application\") }", catalog)).orEmpty()

        assertTrue("LeakCanary:" in section && "`debugImplementation`" in section, section)
    }

    @Test
    fun test_projectChecks_kermit_saysToLogWithIt() {
        val catalog = "kermit = { module = \"co.touchlab:kermit\", version.ref = \"kermit\" }"

        val section = projectChecks(listOf(catalog)).orEmpty()

        assertTrue("Logging: this build has Kermit" in section && "`println`" in section, section)
    }

    @Test
    fun test_projectChecks_kermitByGroupAndNameWithItsKoinModule_saysItOnce() {
        val catalog = """
            kermit-log = {group="co.touchlab", name = "kermit", version.ref = "kermit-version"}
            kermit-koin = { module = "co.touchlab:kermit-koin", version.ref = "kermit-version" }
        """.trimIndent()

        val section = projectChecks(listOf(catalog)).orEmpty()

        assertEquals(1, section.split("Logging:").size - 1, section)
    }

    @Test
    fun test_projectChecks_napier_saysNothingIsLoggedWithoutABase() {
        val catalog = "napier = { module = \"io.github.aakira:napier\", version.ref = \"napier\" }"

        val section = projectChecks(listOf(catalog)).orEmpty()

        assertTrue("this build has Napier" in section && "`Napier.base(DebugAntilog())`" in section, section)
    }

    @Test
    fun test_projectChecks_timber_saysToKeepTheTreeAndItIsAndroidOnly() {
        val catalog = "timber = { group = \"com.jakewharton.timber\", name = \"timber\", version.ref = \"timber\" }"

        val section = projectChecks(listOf(catalog)).orEmpty()

        assertTrue("this build has Timber" in section && "`androidMain`" in section, section)
    }

    @Test
    fun test_projectChecks_immutableCollections_saysWhereToConvert() {
        val catalog = "immutable = { module = \"org.jetbrains.kotlinx:kotlinx-collections-immutable\", version = \"0.4.0\" }"

        val section = projectChecks(listOf(catalog)).orEmpty()

        assertTrue("Immutable collections:" in section && "`toImmutableList()`" in section, section)
    }

    @Test
    fun test_projectChecks_kermitVersionOnly_saysNothingOfLogging() {
        val catalog = "kermit = \"2.0.8\""

        val section = projectChecks(listOf(catalog))

        assertNull(section)
    }

    @Test
    fun test_projectChecks_turbineByGroupAndName_saysUnreadEventsFailTheTest() {
        val catalog = "turbine = { group = \"app.cash.turbine\", name = \"turbine\", version.ref = \"turbine\" }"

        val section = projectChecks(listOf(catalog)).orEmpty()

        assertTrue("Turbine:" in section && "`cancelAndIgnoreRemainingEvents()`" in section, section)
    }

    @Test
    fun test_projectChecks_mockk_saysItIsNotForCommonTest() {
        val catalog = "mockk = { module = \"io.mockk:mockk\", version.ref = \"mockk\" }"

        val section = projectChecks(listOf(catalog)).orEmpty()

        assertTrue("MockK:" in section && "`commonTest`" in section && "`coEvery`" in section, section)
    }

    @Test
    fun test_projectChecks_crashlyticsByLibraryAndPlugin_saysItOnce() {
        val catalog = """
            crashlytics = { module = "com.google.firebase:firebase-crashlytics" }
            crashlytics-plugin = { id = "com.google.firebase.crashlytics", version = "3.0.2" }
        """.trimIndent()

        val section = projectChecks(listOf(catalog)).orEmpty()

        assertEquals(1, section.split("Crashlytics:").size - 1, section)
        assertTrue("`recordException()`" in section && "mapping file" in section, section)
    }

    @Test
    fun test_projectChecks_firebaseAnalyticsOnly_saysNothingOfCrashlytics() {
        val catalog = "analytics = { module = \"com.google.firebase:firebase-analytics\" }"

        val section = projectChecks(listOf(catalog))

        assertNull(section)
    }

    @Test
    fun test_projectChecks_playAppUpdate_saysToCompleteAFlexibleUpdate() {
        val catalog = "update = { module = \"com.google.android.play:app-update-ktx\", version = \"2.1.0\" }"

        val section = projectChecks(listOf("plugins { id(\"com.android.application\") }", catalog)).orEmpty()

        assertTrue("In-app updates:" in section && "`completeUpdate()`" in section, section)
    }

    @Test
    fun test_projectChecks_playAppUpdateByGroupAndName_saysItToo() {
        val catalog = "update = { group = \"com.google.android.play\", name = \"app-update-ktx\", version = \"2.1.0\" }"

        val section = projectChecks(listOf("plugins { id(\"com.android.application\") }", catalog)).orEmpty()

        assertTrue("In-app updates:" in section, section)
    }

    @Test
    fun test_projectChecks_playReviewOnly_saysNothingOfUpdatesOrLeaks() {
        val catalog = "review = { module = \"com.google.android.play:review-ktx\", version = \"2.0.2\" }"

        val section = projectChecks(listOf("plugins { id(\"com.android.application\") }", catalog)).orEmpty()

        assertTrue("In-app updates:" !in section && "LeakCanary:" !in section, section)
    }

    @Test
    fun test_projectChecks_biometricByGroupAndName_saysWhichPromptOptionsFailWhenTheAppRuns() {
        val catalog = "biometric = { group = \"androidx.biometric\", name = \"biometric\", version = \"1.1.0\" }"

        val section = projectChecks(listOf("plugins { id(\"com.android.application\") }", catalog)).orEmpty()

        assertTrue("Biometric:" in section && "`setNegativeButtonText()`" in section, section)
    }

    @Test
    fun test_projectChecks_withoutBiometric_saysNothingOfThePrompt() {
        val section = projectChecks(listOf("plugins { id(\"com.android.application\") }")).orEmpty()

        assertTrue("Biometric:" !in section, section)
    }

    @Test
    fun test_projectChecks_media3_saysToReleaseThePlayerAndDeclareTheServiceType() {
        val catalog = "exoplayer = { module = \"androidx.media3:media3-exoplayer\", version = \"1.8.0\" }"

        val section = projectChecks(listOf("plugins { id(\"com.android.application\") }", catalog)).orEmpty()

        assertTrue("Media3:" in section && "FOREGROUND_SERVICE_MEDIA_PLAYBACK" in section, section)
    }

    @Test
    fun test_projectChecks_withoutMedia3_saysNothingOfThePlayer() {
        val section = projectChecks(listOf("plugins { id(\"com.android.application\") }")).orEmpty()

        assertTrue("Media3:" !in section, section)
    }

    @Test
    fun test_projectChecks_minifiedRelease_saysToRunTheReleaseVariant() {
        val module = "plugins { id(\"com.android.application\") }\nandroid { buildTypes { release {\nisMinifyEnabled = true\n} } }"

        val section = projectChecks(listOf(module)).orEmpty()

        assertTrue("R8:" in section && "build and run the release variant" in section, section)
    }

    @Test
    fun test_projectChecks_minifiedReleaseInGroovy_saysItToo() {
        val module = "plugins { id 'com.android.application' }\nandroid { buildTypes { release {\nminifyEnabled true\n} } }"

        val section = projectChecks(listOf(module)).orEmpty()

        assertTrue("R8:" in section, section)
    }

    @Test
    fun test_projectChecks_releaseNotMinified_saysNothingOfR8() {
        val module = "plugins { id(\"com.android.application\") }\nandroid { buildTypes { release {\nisMinifyEnabled = false\n} } }"

        val section = projectChecks(listOf(module)).orEmpty()

        assertTrue("R8:" !in section, section)
    }

    @Test
    fun test_projectChecks_datetimeInAndroidOnlyBuild_saysNothingOfTheWeb() {
        val catalog = "kotlinx-datetime = { module = \"org.jetbrains.kotlinx:kotlinx-datetime\", version.ref = \"datetime\" }"

        val section = projectChecks(listOf("plugins { id(\"com.android.application\") }", catalog)).orEmpty()

        assertTrue("js-joda" !in section, section)
    }

    @Test
    fun test_includedModules_includeWithoutTheColon_givesThatModuleToo() {
        val settings = "includeBuild(\"build-logic\")\ninclude(\"app\")\ninclude 'core:data', ':feature'"

        val modules = includedModules(settings)

        assertEquals(listOf("app", "core/data", "feature"), modules)
    }

    @Test
    fun test_includedModules_kotlinAndGroovyIncludes_givesEachModulesDirectory() {
        val settings =
            """
            rootProject.name = "app"
            include(":composeApp", ":core:data")
            include(
                ":feature:home",
            )
            include ':legacy'
            // include(":removed")
            """.trimIndent()

        val modules = includedModules(settings)

        assertEquals(listOf("composeApp", "core/data", "feature/home", "legacy"), modules)
    }

    @Test
    fun test_projectChecks_datetimeCompatVersion_saysToKeepTheSuffix() {
        val catalog = "kotlinx-datetime = \"0.7.1-0.6.x-compat\""

        val section = projectChecks(listOf(catalog)).orEmpty()

        assertTrue("Keep the suffix" in section.substringAfter("## What this project's build means"), section)
    }

    @Test
    fun test_projectChecks_datetimePlainVersion_saysNothingOfTheSuffix() {
        val catalog = "kotlinx-datetime = \"0.7.1\""

        val section = projectChecks(listOf(catalog)).orEmpty()

        assertTrue("kotlinx-datetime:" !in section, section)
    }

    @Test
    fun test_projectChecks_navigation3InAMultiplatformBuild_saysEveryKeyIsRegistered() {
        val build = "plugins { kotlin(\"multiplatform\") }"
        val catalog = "nav3-ui = { module = \"org.jetbrains.androidx.navigation3:navigation3-ui\", version.ref = \"nav3\" }"

        val section = projectChecks(listOf(build, catalog)).orEmpty()

        assertTrue(section.startsWith("## What this project's build means for your change"), section)
        assertTrue("`polymorphic(NavKey::class)`" in section, section)
    }

    @Test
    fun test_projectChecks_navigation3InAnAndroidOnlyBuild_saysNothingOfRegisteringKeys() {
        val build = "plugins { id(\"com.android.application\") }"
        val catalog = "nav3-ui = { module = \"androidx.navigation3:navigation3-ui\", version.ref = \"nav3\" }"

        val section = projectChecks(listOf(build, catalog)).orEmpty()

        assertTrue("Navigation 3:" !in section, section)
    }

    @Test
    fun test_projectChecks_coil3_saysNetworkImagesNeedTheirOwnDependency() {
        val catalog = "coil-compose = { module = \"io.coil-kt.coil3:coil-compose\", version.ref = \"coil\" }"

        val section = projectChecks(listOf(catalog)).orEmpty()

        assertTrue(section.startsWith("## What this project's build means for your change"), section)
        assertTrue("`coil-network-ktor3`" in section, section)
    }

    @Test
    fun test_kmpRules_viewModelInCommonCode_isMadeWithAnInitializer() {
        val rules = KMP_RULES

        val named = "`viewModel { MyViewModel() }`" in rules

        assertTrue(named)
    }

    @Test
    fun test_projectChecks_dataStore_saysOneInstanceForEachFile() {
        val catalog = "datastore = { module = \"androidx.datastore:datastore-preferences-core\", version.ref = \"ds\" }"

        val section = projectChecks(listOf(catalog)).orEmpty()

        assertTrue(section.startsWith("## What this project's build means for your change"), section)
        assertTrue("There are multiple DataStores active for the same file" in section, section)
    }

    @Test
    fun test_projectChecks_ktorServerOnly_saysNothingOfClientEngines() {
        val catalog = "ktor-server-core = { module = \"io.ktor:ktor-server-core\", version.ref = \"ktor\" }"

        val section = projectChecks(listOf(catalog))

        assertNull(section)
    }

    @Test
    fun test_projectChecks_pluginInsideABlockComment_isNotNamed() {
        val build = """
            plugins {
                /*
                id("dev.detekt")
                id("app.cash.sqldelight")
                */
                id("com.diffplug.spotless")
            }
        """.trimIndent()

        val section = projectChecks(listOf(build)).orEmpty()

        assertTrue("spotlessCheck" in section, section)
        assertFalse("`./gradlew detekt`" in section || "verifySqlDelightMigration" in section, section)
    }

    @Test
    fun test_projectChecks_filePatternWithASlashAndStar_doesNotHideWhatFollows() {
        val build = """
            spotless { kotlin { target("**/*.kt") } }
            plugins { id("dev.detekt") }
        """.trimIndent()

        val section = projectChecks(listOf(build)).orEmpty()

        assertTrue("`./gradlew detekt`" in section, section)
    }

    @Test
    fun test_isKmpBuild_pluginAfterAOneLineBlockComment_isSeen() {
        val build = "/* the shared module */\nplugins { kotlin(\"multiplatform\") }"

        val kmp = isKmpBuild(build)

        assertTrue(kmp)
    }

    @Test
    fun test_projectChecks_sqlDelight_namesTheMigrationCheck() {
        val catalog = "sqldelight = { id = \"app.cash.sqldelight\", version.ref = \"sqldelight\" }"

        val section = projectChecks(listOf(catalog)).orEmpty()

        assertTrue("`./gradlew verifySqlDelightMigration`" in section, section)
    }

    @Test
    fun test_projectChecks_room_asksForAVersionAMigrationAndTheSchemaFile() {
        val catalog = "room = { id = \"androidx.room\", version.ref = \"room\" }"

        val section = projectChecks(listOf(catalog)).orEmpty()

        assertTrue("- Room: a changed entity needs a higher database version and a migration" in section, section)
        assertTrue("commit the schema file" in section, section)
    }

    @Test
    fun test_projectChecks_roomAsALibraryOnly_stillBringsTheRoomLine() {
        val catalog = "room-runtime = { module = \"androidx.room:room-runtime\", version.ref = \"room\" }"

        val section = projectChecks(listOf(catalog)).orEmpty()

        assertTrue("- Room: " in section, section)
    }

    @Test
    fun test_printedRules_projectThatNamesACheck_endsWithItsChecks() {
        val build = """plugins { id("dev.detekt") }"""

        val printed = printedRules(listOf(build))

        assertTrue(printed.startsWith(KMP_RULES))
        assertTrue(COMPOSE_RULES in printed)
        assertTrue(printed.endsWith("`./gradlew :<module>:tasks --all` lists them"), printed.takeLast(200))
    }

    @Test
    fun test_printedRules_noBuildFiles_isTheTwoRuleSets() {
        val printed = printedRules(emptyList())

        assertEquals(KMP_RULES + "\n\n" + COMPOSE_RULES, printed)
    }

    @Test
    fun test_projectChecks_checksWithNoVariantTask_sayNothingAboutFlavors() {
        val build = listOf("plugins { id(\"app.cash.licensee\"); id(\"app.cash.sqldelight\") }")

        val section = projectChecks(build).orEmpty()

        assertFalse("product flavors" in section, section)
    }

    @Test
    fun test_projectChecks_taskNamedForAVariant_saysWhereAFlavorGoes() {
        val build = listOf("plugins { id(\"app.cash.paparazzi\") }")

        val section = projectChecks(build).orEmpty()

        assertTrue("verifyPaparazziFreeDebug" in section, section)
    }

    @Test
    fun test_projectChecks_previewScreenshotBuild_putsTheFlavorInItsOwnTask() {
        val build = "plugins { id(\"com.android.compose.screenshot\") }"

        val section = projectChecks(listOf(build))

        assertTrue("validateFreeDebugScreenshotTest" in section.orEmpty(), section)
        assertFalse("Roborazzi" in section.orEmpty(), section)
    }

    @Test
    fun test_projectChecks_noTaskNamedForAVariant_saysNothingOfFlavors() {
        val build = listOf("plugins { id(\"io.gitlab.arturbosch.detekt\") }")

        val section = projectChecks(build).orEmpty()

        assertTrue("flavor" !in section, section)
    }

    @Test
    fun test_threadRules_kmpProjectWithKotlinter_namesLintKotlin() {
        val buildFiles = listOf(
            """
            kotlinMultiplatform = { id = "org.jetbrains.kotlin.multiplatform" }
            kotlinter = { id = "org.jmailen.kotlinter", version.ref = "kotlinter" }
            """.trimIndent(),
        )

        val rules = threadRules(null, buildFiles)

        assertTrue("./gradlew lintKotlin" in rules.orEmpty().substringAfter("## This project's checks", ""))
    }

    @Test
    fun test_threadRules_kmpProjectWithNoLinter_hasNoChecksSection() {
        val buildFiles = listOf("""plugins { kotlin("multiplatform") }""")

        val rules = threadRules(null, buildFiles)

        assertTrue("## This project's checks" !in rules.orEmpty())
    }

    @Test
    fun test_threadRules_linterWithoutKmpOrCompose_givesNothing() {
        val buildFiles = listOf("""plugins { id("io.gitlab.arturbosch.detekt") }""")

        val rules = threadRules(null, buildFiles)

        assertNull(rules)
    }

    @Test
    fun test_kmpRules_newApp_tellsTheAgentToAskAboutModules() {
        val structure = KMP_RULES.substringAfter("## Project structure").substringBefore("## Source sets")

        assertTrue("ask the user before you create anything" in structure)
        assertTrue("<name>/api/" in structure && "<name>/impl/" in structure)
    }

    @Test
    fun test_kmpRules_testsSection_saysHostTestsMustBeTurnedOn() {
        val tests = KMP_RULES.substringAfter("## Tests").substringBefore("## Done means")

        val rule = tests.substringAfter("`testAndroidHostTest`")

        assertTrue("`withHostTest {}`" in rule, rule)
        assertTrue("never run" in rule, rule)
    }

    @Test
    fun test_kmpRules_doneSection_asksForTheIosLinkAndTheSwiftBuild() {
        val done = KMP_RULES.substringAfter("## Done means")

        val names =
            listOf(
                "linkDebugFrameworkIosSimulatorArm64",
                "Gradle does not compile the Swift",
                "xcodebuild build -project",
                "CODE_SIGNING_ALLOWED=NO",
            )

        names.forEach { assertTrue(it in done, it) }
    }

    @Test
    fun test_kmpRules_composeSection_saysWhereResourcesLiveAndWhatGeneratesRes() {
        val compose = KMP_RULES.substringAfter("## Compose Multiplatform").substringBefore("## Architecture")

        val names = listOf("`src/commonMain/composeResources/`", "generateResourceAccessorsForCommonMain")

        names.forEach { assertTrue(it in compose, it) }
    }

    @Test
    fun test_kmpRules_sourceSetsSection_namesWhatTheJvmGaveAndCommonLacks() {
        val sourceSets = KMP_RULES.substringAfter("## Source sets").substringBefore("## Kotlin")

        val names = listOf("`String.format`", "`synchronized`", "`java.util.UUID`", "`kotlin.uuid.Uuid`", "`Mutex`", "ExperimentalUuidApi")

        names.forEach { assertTrue(it in sourceSets, it) }
    }

    @Test
    fun test_kmpRules_platformSection_saysAnUnannotatedThrowEndsTheIosApp() {
        val platform = KMP_RULES.substringAfter("## Platform code").substringBefore("## Gradle")

        val rule = platform.substringAfter("`@Throws(...)`")

        assertTrue("it ends the app" in rule, rule)
        assertTrue("only `CancellationException`" in rule, rule)
    }

    @Test
    fun test_kmpRules_composeSection_saysInsetsComeFromTheSystemNotFromANumber() {
        val compose = KMP_RULES.substringAfter("## Compose Multiplatform").substringBefore("## Architecture")

        val names =
            listOf("edge to edge", "`WindowInsets.safeDrawing`", "never hard-code the height of a status bar", "`enableEdgeToEdge()`")

        names.forEach { assertTrue(it in compose, it) }
    }

    @Test
    fun test_kmpRules_beforeYouWrite_sendsTheAgentToTheFormatterAndLinterConfiguration() {
        val before = KMP_RULES.substringAfter("## Before you write").substringBefore("## Project structure")

        val names = listOf("`.editorconfig`", "`detekt.yml`", "`lint.xml`", "not by hand")

        names.forEach { assertTrue(it in before, it) }
    }

    @Test
    fun test_kmpRules_kotlinSection_forbidsSilencingLints() {
        val kotlin = KMP_RULES.substringAfter("## Kotlin").substringBefore("## Platform code")

        val forbids = "@Suppress" in kotlin && "No `!!`" in kotlin

        assertTrue(forbids)
    }

    @Test
    fun test_composeRules_text_holdsEveryRule() {
        val rules = COMPOSE_RULES.lines().count { it.startsWith("- `") }

        assertEquals(43, rules)
    }

    @Test
    fun test_rules_text_fitsTheWidthOfTheProject() {
        val longest = (KMP_RULES + "\n" + COMPOSE_RULES).lines().maxOf { it.length }

        assertTrue(longest <= 100, "longest line is $longest")
    }
}
