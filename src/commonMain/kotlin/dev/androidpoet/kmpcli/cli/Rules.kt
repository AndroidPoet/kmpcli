package dev.androidpoet.kmpcli.cli

/**
 * The first half of what `kmpcli rules` prints, and what an agent is given when its thread works in a Kotlin
 * Multiplatform project: how to build such an app so that it compiles on every target and reads
 * like the rest of the project. Short on purpose, because the agent reads it in every thread.
 */
val KMP_RULES = """
# Building a Kotlin Multiplatform app

This is a Kotlin Multiplatform project. Follow the project's own conventions first; where it has
none, follow these.

## Before you write

- Read `settings.gradle.kts`, `gradle/libs.versions.toml` and the build file of the module you
  will change. They say which targets exist, which libraries are there, and how modules are named.
- Look at one finished feature next to yours and copy its structure, naming and test style.
- Read `.editorconfig` and the linter's configuration (`detekt.yml`, `lint.xml`) where they
  exist. Line length, trailing commas and which rules are on are the project's choice: write to
  them from the first line, and format with the project's task, not by hand.

## Project structure

- An existing project keeps the structure it has. Do not split or merge modules unasked.
- For a new app, or a project that has no feature yet, ask the user before you create anything:
  one shared module, or several modules? Wait for the answer; do not pick for them. One module
  suits a small app or a prototype; several suit an app with many features or more than one
  developer, at the price of more build files.
- If the prompt already says which, do that and do not ask. If you asked and nobody can answer
  (you run in the background, or another agent started you), create nothing: end the turn by
  saying that this choice is open.
- One module: a `shared` module with a package per feature, and the same layers as packages
  (`model`, `data`, `domain`, `ui`).
- Several modules:

```
app/
  shared/          the app itself in common code: navigation host, dependency graph, App()
  androidApp/      one thin entry point per platform; no logic
  desktopApp/
  webApp/
iosApp/            the Xcode project that embeds app/shared
core/
  model/           plain data classes, no dependencies
  common/          dispatchers, result types, small utilities
  network/         HTTP client and remote data sources
  database/        local database and its DAOs
  datastore/       key-value preferences
  data/            repositories: interfaces and their implementations
  domain/          use cases that combine repositories
  navigation/      navigation keys and the navigator shared by features
  designsystem/    theme, colours, type, base components; knows no model
  ui/              composables that show model types, reused by features
  testing/         fakes and test rules for the other modules
feature/
  <name>/api/      the feature's navigation key and nothing else
  <name>/impl/     its screen, ViewModel, UiState and entry provider
build-logic/
  convention/      one convention plugin per kind of module
```

- Add only the core modules the app needs now; an empty module is noise.
- A feature's `impl` depends on core modules and on the `api` of other features, never on
  another `impl`. Core modules never depend on a feature. `app/shared` is the only module that
  sees every `impl`.
- `model` depends on nothing; `data` depends on `network`, `database` and `datastore`; `domain`
  depends on `data`; features depend on `domain`, `data`, `ui` and `designsystem`.
- A module's build file applies a convention plugin (library, Compose library, feature api,
  feature impl, application) and lists its dependencies; targets and compiler options are set in
  the convention plugin only.
- Name modules with type-safe project accessors (`projects.core.data`).

## Source sets

- Code goes in `commonMain` unless it needs a platform API. `commonMain` never imports `java.*`,
  `android.*`, `platform.*` or a library that is not multiplatform.
- For a platform capability, declare an interface in `commonMain` and implement it per platform,
  handed over by dependency injection. Use `expect`/`actual` for small functions and factories,
  not for whole classes.
- What the JVM gave for free is not in `commonMain`: no `String.format`, `synchronized`, `Thread`
  or `java.util.UUID`. Use string templates and `padStart`, a `Mutex`, coroutines, and
  `kotlin.uuid.Uuid` (stable from Kotlin 2.4; before it, `@OptIn(ExperimentalUuidApi::class)`).
- Use the default hierarchy (`iosMain`, `appleMain`, `nativeMain`); do not wire `dependsOn` by hand.
- Before adding a library to `commonMain`, check that it publishes every target the module
  declares. Do not add or remove a target unless you were asked to.

## Kotlin

- `val` and read-only collections (`List`, not `MutableList`) by default. A public API never
  exposes a mutable type.
- No `!!`. Model absence with a nullable type and handle it (`?:`, `?.let`), or state the
  invariant with `requireNotNull(x) { "why it cannot be null" }`.
- A closed set of cases is a `sealed interface` or an `enum`, and a `when` over it has no `else`:
  a new case then fails to compile until it is handled.
- Declarations are `private` or `internal` unless another module needs them.
- A value is a `data class`; an id or a unit that must not be mixed up with another is a
  `value class` (`UserId`, not `String`).
- Time comes from a `Clock` that is passed in, never from `System.currentTimeMillis()`, so common
  code compiles everywhere and a test can set the time.
- No wildcard imports, no commented-out code, no `TODO()` left in a path that runs.
- Do not silence a compiler warning or a lint finding (`@Suppress`, a baseline file, a disabled
  rule) to get a green build. Fix the cause, or say which finding you left and why.

## Platform code

- Android: nothing that outlives a screen holds an `Activity` or a `View`; inject the application
  `Context` where one is needed. A permission is declared in the manifest of the module that
  uses it and asked for at the moment it is needed.
- iOS: the Swift code in `iosApp` starts the shared UI and nothing more; app logic is not written
  a second time in Swift.
- iOS: a function that Swift calls and that can throw is annotated `@Throws(...)` with the
  exceptions it throws. Without it the exception does not reach Swift's `catch`: it ends the app.
  That holds for a `suspend` function too, which by itself passes on only `CancellationException`.
- Do not change `minSdk`, `compileSdk`, `targetSdk`, the iOS deployment target or the
  application id unless you were asked to.

## Gradle

- Every version lives in `gradle/libs.versions.toml`. Add the library there and use the
  `libs.` accessor; never write a version in a build file.
- Do not change the Kotlin, Compose, Android Gradle Plugin or Gradle version to make an error go
  away. They are tied to each other; a version change is its own task, with the user's consent.
- Build logic shared by modules belongs in a convention plugin, not in `allprojects` or
  `subprojects`. Register tasks lazily (`tasks.register`) and keep the configuration cache working.
- Run the narrowest task that proves the change, for the module you changed.
  `./gradlew :<module>:tasks --group verification` lists the test tasks.

## Compose Multiplatform

```kotlin
@Composable
fun Avatar(
    imageUrl: String,                 // required parameters first
    onClick: () -> Unit,              // required event lambdas before modifier
    modifier: Modifier = Modifier,    // modifier is the first optional parameter
    enabled: Boolean = true,
    content: @Composable () -> Unit,  // the main content slot is the trailing lambda
) {
    Box(modifier.clip(CircleShape).clickable(enabled = enabled, onClick = onClick)) { content() }
}
```

- Every public composable that emits UI takes `modifier: Modifier = Modifier` and applies it to
  its root node only, first in the chain. Children start from a fresh `Modifier`.
- Hoist state: a composable takes values and `onX` lambdas (`onClick`, not `onClicked`). Never
  pass a ViewModel, a `MutableState` or a mutable collection down the tree.
- State created in a composable is wrapped in `remember`; use `mutableIntStateOf` and its
  siblings for primitives, and `rememberSaveable` for what must survive a configuration change.
- A composable either emits UI (PascalCase, one root node) or returns a value (camelCase).
- A lambda parameter used inside `LaunchedEffect` or `DisposableEffect` is a key of the effect or
  is read through `rememberUpdatedState`.
- Read a value that changes every frame in a lambda modifier (`graphicsLayer { }`, `offset { }`),
  not in composition.
- Text, images and fonts come from Compose Multiplatform resources (`Res.string.title`), not from
  hard-coded strings or Android `R`.
- They live in `src/commonMain/composeResources/` (`values/strings.xml`, `drawable/`, `font/`).
  `Res.string.x` is generated from the files: after you add one it is unresolved until
  `./gradlew :<module>:generateResourceAccessorsForCommonMain` or the next build has run.
- A screen draws edge to edge on Android and on iOS. Apply the padding that `Scaffold` hands its
  content, or `WindowInsets.safeDrawing`; never hard-code the height of a status bar, a notch or
  a home indicator. An Android activity that targets an SDK below 35 calls `enableEdgeToEdge()`.
- Previews are `private`.
- When the project uses Compose, the full list of Compose rules follows this text.

## Architecture

- One direction: the screen sends events, the ViewModel changes its state, the screen renders it.
- A ViewModel lives in `commonMain`, exposes one `StateFlow<UiState>`, and holds no composable,
  context, view or other platform type. `UiState` is a sealed interface (loading, content, error).
- The screen collects it with `collectAsStateWithLifecycle()` and hands plain values to
  stateless composables.
- Data comes through repository interfaces. A ViewModel does not know about HTTP or SQL.

## Coroutines

- Launch from a scope that has an owner (`viewModelScope`, a scope passed in); never `GlobalScope`.
- Inject dispatchers instead of naming `Dispatchers.IO` in common code.
- Never swallow `CancellationException`: rethrow it, also from `runCatching` and broad `catch`.
- Expose `Flow` and `suspend` functions from repositories; do not block a thread.

## Tests

- Tests for common code go in `commonTest` with `kotlin.test` and `runTest`.
- Use fakes written by hand for your interfaces: most mocking libraries are JVM-only.
- A bug fix comes with the test that fails without it.
- A test task is named for its target: `jvmTest` (`desktopTest` for `jvm("desktop")`),
  `iosSimulatorArm64Test`, `wasmJsTest`; on Android `testDebugUnitTest`. `:<module>:check` runs
  all of them.
- `wasmJsTest` and `jsTest` of a `browser()` target run in headless Chrome. Without one the
  task fails before any test runs: report that as it is, not as a failing test.
- A module on `com.android.kotlin.multiplatform.library` has `testAndroidHostTest` instead, and
  only when its `android {}` block turns host tests on (`withHostTest {}`). Without that, tests
  in `androidHostTest` are never run and no task fails: turn it on before you add one.
- Tests that pass on the JVM prove nothing for iOS: common code can call what only the JVM has.
  Run the iOS tests too when you changed `commonMain` or `iosMain` (`iosSimulatorArm64Test`).

## Done means

- The module compiles for every target it declares, not only the one you looked at. On macOS,
  compile iOS too: `./gradlew :<module>:compileKotlinIosSimulatorArm64`.
- In the module that makes the iOS framework, compiling is not linking: a missing native library
  or a duplicate symbol shows only in `./gradlew :<module>:linkDebugFrameworkIosSimulatorArm64`.
  Run it when you added a dependency or touched `iosMain`.
- Gradle does not compile the Swift in `iosApp`. If you renamed, moved or removed what Swift
  calls, build the app too, with the project's own names, or say that you did not:
  `xcodebuild build -project iosApp/iosApp.xcodeproj -scheme iosApp
  -destination 'generic/platform=iOS Simulator' CODE_SIGNING_ALLOWED=NO`.
- Its tests pass, and so do the checks the project runs in CI. Its CI configuration
  (`.github/workflows`, `.circleci`) names the tasks; run those for the module you changed.
- You say which commands you ran and what they printed. If you could not run one, say so.
""".trim()

/** How a line that is only a comment starts, in a Gradle script and in a version catalog. */
private val COMMENT_STARTS = listOf("//", "/*", "*", "#")

/**
 * The lines of a build file's [text] that are not comments, each without the comment that ends it. What a build
 * has commented out it does not use. The space before `//` keeps the address of a repository whole.
 */
private fun liveLines(text: String): List<String> =
    text.lines().map { it.trim().substringBefore(" //") }.filterNot { line -> COMMENT_STARTS.any(line::startsWith) }

private val KMP_MARKERS = listOf("org.jetbrains.kotlin.multiplatform", "kotlin(\"multiplatform\")", "kotlinMultiplatform")

/** Whether a Gradle build file or version catalog with this [text] belongs to a Kotlin Multiplatform build. */
fun isKmpBuild(text: String): Boolean = liveLines(text).any { line -> KMP_MARKERS.any { it in line } }

private val COMPOSE_MARKERS = listOf("org.jetbrains.compose", "androidx.compose", "org.jetbrains.kotlin.plugin.compose")

/** Whether a Gradle build file or version catalog with this [text] belongs to a build that uses Compose. */
fun isComposeBuild(text: String): Boolean = liveLines(text).any { line -> COMPOSE_MARKERS.any { it in line } }

/**
 * The rules for an agent whose thread works in a project with these [buildFiles] (their text),
 * or null when the project is neither Kotlin Multiplatform nor Compose.
 */
fun projectRules(buildFiles: List<String>): String? = listOfNotNull(
    KMP_RULES.takeIf { buildFiles.any(::isKmpBuild) },
    COMPOSE_RULES.takeIf { buildFiles.any(::isComposeBuild) },
).takeIf { it.isNotEmpty() }?.joinToString("\n\n")

private const val ANDROID_LINT =
    "Android lint, in a module that applies the Android application or library plugin: `./gradlew :<module>:lint`"

/**
 * A module on the Kotlin Multiplatform Android library plugin has no `lint` task of its own; the lint plugin adds it.
 * Told only `:<module>:lint`, an agent meets "task not found" and takes it that there is no lint to run.
 */
private const val KMP_ANDROID_LINT =
    "Android lint, in a module that applies `com.android.kotlin.multiplatform.library`: `./gradlew :<module>:lint`. " +
        "The task is there only when the module also applies `com.android.lint`; without it, say that lint does not run " +
        "on that module"

/** A screenshot test fails on every change to a screen, wanted or not; new reference images are for the wanted ones. */
private const val NEW_GOLDENS = "If you were asked to change how a screen looks, run the matching"

/** The first task in a check's line that is named for the debug variant, as `verifyPaparazziDebug`. */
private val VARIANT_TASK = Regex("`(?:\\./gradlew )?(\\w*Debug\\w*)`")

/**
 * A task named for a variant does not exist in a build with product flavors, and Gradle only says that it is not
 * found. The example is [task], one of the project's own, with a flavor in it.
 */
private fun flavoredTasks(task: String): String =
    "A task with `Debug` in its name is for a build without product flavors. With them the flavor\ncomes before it " +
        "(`${task.replaceFirst("Debug", "FreeDebug")}`); `./gradlew tasks --all` lists the names the build has."

/**
 * The report is advice: the task fails only where the build asks it to, so a green run does not mean a clean one.
 */
private const val DEPENDENCY_HEALTH =
    "dependency health: `./gradlew buildHealth` (`:<module>:projectHealth` for one module) names a dependency that is " +
        "declared and not used, used and not declared, or `api` where `implementation` would do. It fails only where " +
        "the build sets `severity(\"fail\")`, so read what it prints about the dependencies you touched"

/**
 * In explicit API mode the compiler refuses a public declaration that does not say it is one, and an agent that
 * answers by writing `public` everywhere publishes what should have stayed inside the module.
 */
private const val EXPLICIT_API =
    "explicit API mode: the compiler refuses a declaration without a visibility modifier, and a public one without " +
        "its type written out. Make a new declaration `internal` unless another module is to use it; do not answer " +
        "the error by writing `public`"

private const val WARNINGS_AS_ERRORS =
    "warnings are errors (`allWarningsAsErrors`): a deprecated call or an unused variable you add fails the build, " +
        "and each target compiles on its own, so compile all of them (`./gradlew assemble`). Do not turn the flag off"

/**
 * The annotation is in the library and the serializer comes from the compiler plugin, so a module with the first
 * and without the second compiles, and fails the first time something is encoded.
 */
private const val SERIALIZATION =
    "kotlinx.serialization: a module with `@Serializable` classes applies the plugin itself " +
        "(`kotlin(\"plugin.serialization\")`). Without it the code compiles and fails when it runs: \"Serializer for " +
        "class ... is not found\". Look at the `plugins` block of a module before you add the first one to it"

private val CHECK_MARKERS = listOf(
    "org.jlleitschuh.gradle.ktlint" to "ktlint: `./gradlew ktlintCheck` (`ktlintFormat` fixes what it can)",
    "com.diffplug.spotless" to "Spotless: `./gradlew spotlessCheck` (`spotlessApply` fixes the formatting)",
    "org.jmailen.kotlinter" to "kotlinter: `./gradlew lintKotlin` (`formatKotlin` fixes what it can)",
    "io.gitlab.arturbosch.detekt" to
        "detekt: `./gradlew detekt`. In a multiplatform module that task reads `src/main` only, unless the build sets " +
        "`source`: where it ends as `NO-SOURCE` it checked nothing, and the task of the source set is the one to run " +
        "(`detektMetadataCommonMain`, `detektJvmMain`)",
    "dev.detekt" to
        "detekt: `./gradlew detekt`. In a multiplatform module that task reads `src/main` only, unless the build sets " +
        "`source`: where it ends as `NO-SOURCE` it checked nothing. Run the detekt task of the source set you changed; " +
        "`./gradlew :<module>:tasks --all` lists them",
    "explicitApi" to EXPLICIT_API,
    "-Xexplicit-api" to EXPLICIT_API,
    "allWarningsAsErrors" to WARNINGS_AS_ERRORS,
    "com.android.application" to ANDROID_LINT,
    "com.android.library" to ANDROID_LINT,
    "com.android.kotlin.multiplatform.library" to KMP_ANDROID_LINT,
    "io.nlopez.compose.rules" to "Compose Rules run inside the linter above, so a broken Compose rule fails it",
    "org.jetbrains.kotlinx.binary-compatibility-validator" to
        "public API: `./gradlew apiCheck`. If you were asked to change the public API, run `apiDump` and say that you did",
    "abiValidation" to
        "public API: `./gradlew checkKotlinAbi` (`checkLegacyAbi` before the tasks were renamed). If you were asked to " +
        "change the public API, run `updateKotlinAbi` (`updateLegacyAbi`) and say that you did",
    "org.jetbrains.kotlinx.kover" to
        "coverage: `./gradlew koverVerify`, which fails when the change takes coverage under the bound the build sets",
    "io.github.takahirom.roborazzi" to
        "screenshots: `./gradlew verifyRoborazziDebug` (`verifyRoborazziDesktop` for a desktop target). $NEW_GOLDENS " +
        "`recordRoborazzi...` task and say that you did",
    "app.cash.paparazzi" to
        "screenshots: `./gradlew verifyPaparazziDebug`. $NEW_GOLDENS `recordPaparazziDebug` task and say that you did",
    "com.android.compose.screenshot" to
        "screenshots: `./gradlew validateDebugScreenshotTest`. $NEW_GOLDENS `updateDebugScreenshotTest` task and say " +
        "that you did",
    "com.dropbox.dependency-guard" to
        "dependencies: `./gradlew dependencyGuard`, which fails when the change adds, removes or moves the version of " +
        "a dependency. If you were asked to change dependencies, run `dependencyGuardBaseline` and say that you did",
    "com.squareup.sort-dependencies" to
        "dependency order: `./gradlew checkSortDependencies` (`sortDependencies` puts them in order)",
    "com.autonomousapps.dependency-analysis" to DEPENDENCY_HEALTH,
    "com.autonomousapps.build-health" to DEPENDENCY_HEALTH,
    "app.cash.licensee" to
        "licenses: `./gradlew licensee`, which fails when a dependency you added has a license the build does not " +
        "allow. Say which one it is; do not add the license to the allowed ones yourself",
    "com.github.skydoves.compose.stability.analyzer" to
        "Compose stability: `./gradlew stabilityCheck`, which fails when the stability of a composable's parameters " +
        "is no longer what the `.stability` file records. Make the type stable again; if the change was asked for, " +
        "run `stabilityDump` and say that you did",
    "app.cash.sqldelight" to
        "SQLDelight: `./gradlew verifySqlDelightMigration`, which fails when the migrations (`.sqm`) do not end at " +
        "the schema the `.sq` files now describe. Where the project keeps migrations, a changed table needs a new one",
    "kotlinx-serialization" to SERIALIZATION,
    "kotlinx.serialization" to SERIALIZATION,
    "ktor-client" to
        "Ktor: `HttpClient()` looks for its engine when it is created. Each target needs an engine dependency in its " +
        "own source set (OkHttp on Android and the JVM, Darwin on iOS, Js on the web); a target without one compiles, " +
        "and fails there with \"Failed to find HTTP client engine implementation\"",
    "io.insert-koin" to
        "Koin: a definition that is missing fails when the app starts, not when it compiles. Where the project has a " +
        "test that calls `verify()` (`checkModules()` in older code), run it after you change a Koin module; say so if it has none",
    "androidx.room" to
        "Room: a changed entity needs a higher database version and a migration (or an `AutoMigration`); the same " +
        "version with another schema fails when the app opens a database it made before. Where the build exports " +
        "schemas (`room { schemaDirectory(...) }`), build the module and commit the schema file it writes",
)

/**
 * The Maven coordinates of the plugins whose id is not part of them. The build of the convention plugins, and a
 * catalog that lists a plugin as a library for it, name a plugin by its coordinates only.
 */
private val PLUGIN_COORDINATES = mapOf(
    "org.jlleitschuh.gradle.ktlint" to "org.jlleitschuh.gradle:ktlint-gradle",
    "org.jmailen.kotlinter" to "org.jmailen.gradle:kotlinter-gradle",
    "org.jetbrains.kotlinx.binary-compatibility-validator" to "org.jetbrains.kotlinx:binary-compatibility-validator",
    "org.jetbrains.kotlinx.kover" to "org.jetbrains.kotlinx:kover-gradle-plugin",
    "com.autonomousapps.dependency-analysis" to "com.autonomousapps:dependency-analysis-gradle-plugin",
    "com.squareup.sort-dependencies" to "com.squareup:sort-dependencies-gradle-plugin",
    "com.github.skydoves.compose.stability.analyzer" to "com.github.skydoves:compose-stability-gradle",
)

/** Every way a build file may name the plugin with the id [marker]. */
private fun namesOf(marker: String): List<String> = listOfNotNull(marker, PLUGIN_COORDINATES[marker])

/**
 * Whether [line] names [marker] to switch it off. Only a compiler flag is set to a value; a plugin that the
 * root build names with `apply false` is one that its modules apply.
 */
private fun turnsOff(line: String, marker: String): Boolean = marker == "allWarningsAsErrors" && "false" in line

/**
 * How the entries start that are no check with a task: what a library or a compiler setting of the build asks of
 * a change. Told to "run each one", an agent looks for a command that is not there.
 */
private val NOTE_STARTS = listOf("Ktor:", "Koin:", "Room:", "kotlinx.serialization:", "explicit API mode:", "warnings are errors")

/**
 * The linters that a project with these [buildFiles] (their text) names, as a section that tells
 * the agent to run them, or null when it names none. A rule the agent is only told about may be
 * skipped; a command it is told to run fails.
 */
fun projectChecks(buildFiles: List<String>): String? {
    val lines = buildFiles.flatMap(::liveLines)
    val (notes, checks) = CHECK_MARKERS
        .filter { (marker, _) -> lines.any { line -> namesOf(marker).any { it in line } && !turnsOff(line, marker) } }
        .map { it.second }
        .distinct()
        .partition { text -> NOTE_STARTS.any(text::startsWith) }
    val checkSection = checks.takeIf { it.isNotEmpty() }?.let {
        "## This project's checks\n\nThe build names these. Run each one that the module you changed applies, " +
            "and fix what it\nreports, before you say the work is done. Where CI runs one under another task name\n" +
            "(`detektAll`), run the task CI runs:\n\n" + checks.joinToString("\n") { "- $it" } +
            checks.firstNotNullOfOrNull { VARIANT_TASK.find(it) }?.let { "\n\n" + flavoredTasks(it.groupValues[1]) }.orEmpty()
    }
    val noteSection = notes.takeIf { it.isNotEmpty() }?.let {
        "## What this project's build means for your change\n\nNo task checks these; a mistake here compiles " +
            "and shows later:\n\n" + notes.joinToString("\n") { "- $it" }
    }
    return listOfNotNull(checkSection, noteSection).takeIf { it.isNotEmpty() }?.joinToString("\n\n")
}

/** A step that runs Gradle or a script of the repository: the command, then what it is given. */
private val CI_COMMAND = Regex("""^(\./[A-Za-z0-9_./-]+|gradle)((?:\s+[^#|&;>"']+)?)""")

/** What comes before the command of a step, in GitHub's workflows and in CircleCI's and GitLab's configuration. */
private val STEP_KEYS = listOf("run:", "command:", "script:")

/** Bitrise runs Gradle through a step that is given the tasks, not a command line. */
private const val BITRISE_GRADLE_TASK = "gradle_task:"

/**
 * A workflow publishes and signs too, and writes baselines to compare them. Those are not checks: an agent has no
 * business shipping, and one that writes a baseline again has made its own change pass.
 */
private val NOT_A_CHECK = Regex(
    "(?i:publish|upload|deploy|promote|release|secret|firebase|fastlane)|" +
        "(^|[ :])sign|Sign[A-Z]|[sS]igning|" +
        "Dump|Baseline|recordPaparazzi|recordRoborazzi|updateKotlinAbi|updateLegacyAbi|update\\w*ScreenshotTest",
)

/** The unit tests and the lint of the release variant build nothing that ships. */
private val RELEASE_VARIANT_CHECK = Regex("""\b(test|lint)Release\w*""")

/** A command that ends a line with a backslash goes on in the next line. */
private val CONTINUED_LINE = Regex("""[ \t]*\\[ \t]*\n\s*""")

/** A file of the repository that is run has no extension, or the extension of a script. */
private val SCRIPT_NAME = Regex("""/[^./]+(\.sh|\.py|\.main\.kts)?$""")

private const val CI_COMMANDS_SHOWN = 8

/** Flags that publish a scan of the build. CI has agreed to that; a machine an agent works on has not. */
private val SENDS_THE_BUILD_AWAY = setOf("--scan", "-Pscan")

/** Whether [command] is one an agent can run as a check: a script, or Gradle with a task, with nothing CI fills in. */
private fun isCheck(command: String): Boolean {
    val words = command.split(' ').filter(String::isNotEmpty)
    val runsSomething = if (words.first() ==
        "./gradlew"
    ) {
        words.drop(1).any { !it.startsWith("-") }
    } else {
        SCRIPT_NAME.containsMatchIn(words.first())
    }
    return runsSomething && '$' !in command && !NOT_A_CHECK.containsMatchIn(command.replace(RELEASE_VARIANT_CHECK, ""))
}

/**
 * The commands that the workflows with these texts ([ciFiles]) run, as written there: Gradle, and the scripts of
 * the repository (`./verify`), which is where a project keeps a gate that is more than one task. Left out are
 * the ones that ship something, the ones that write a baseline, and the ones that need what only CI has.
 */
fun ciCommands(ciFiles: List<String>): List<String> = ciFiles
    .flatMap { liveLines(it.replace(CONTINUED_LINE, " ")) }
    .map { line -> STEP_KEYS.fold(line.removePrefix("- ")) { rest, key -> rest.removePrefix(key) }.trim() }
    .mapNotNull { step ->
        CI_COMMAND.find(if (step.startsWith(BITRISE_GRADLE_TASK)) "gradle " + step.removePrefix(BITRISE_GRADLE_TASK) else step)
    }
    .map { match -> (match.groupValues[1].replace(Regex("^gradle$"), "./gradlew") + " " + match.groupValues[2].trim()).trim() }
    .map { command -> command.split(' ').filter { it.isNotEmpty() && it !in SENDS_THE_BUILD_AWAY }.joinToString(" ") }
    .filter(::isCheck)
    .distinct()
    .take(CI_COMMANDS_SHOWN)

/**
 * What CI runs in a project whose workflows have these texts, as a section, or null when they run no such
 * command. The task CI runs is the one that decides whether the change is accepted, whatever the build names.
 */
fun ciChecks(ciFiles: List<String>): String? = ciCommands(ciFiles).takeIf { it.isNotEmpty() }?.let { commands ->
    "## What CI runs\n\nThe project's CI configuration runs these. The change is not done until the ones that cover\n" +
        "the module you changed pass on your machine. One that needs what the machine lacks (a device, an\n" +
        "emulator) you name in your report instead:\n\n" + commands.joinToString("\n") { "- `$it`" }
}

/**
 * The rules for a thread. [setting] is what `KMPCLI_RULES` says: `off` for none, `on` for both
 * sets wherever the thread works (a new app has no build files yet), anything else for what the
 * project's [buildFiles] call for. The project's own checks, if it names any, come last.
 */
fun threadRules(setting: String?, buildFiles: List<String>, ciFiles: List<String> = emptyList()): String? {
    val rules = when (setting) {
        "off" -> null
        "on" -> "$KMP_RULES\n\n$COMPOSE_RULES"
        else -> projectRules(buildFiles)
    }
    return rules?.let { listOfNotNull(it, projectChecks(buildFiles), ciChecks(ciFiles)).joinToString("\n\n") }
}

/**
 * What `kmpcli rules` prints in a directory with these [buildFiles] (their text): both rule sets,
 * and the project's own checks when it names any. An agent that writes prompts for the project
 * reads here which Gradle task proves the work.
 */
fun printedRules(buildFiles: List<String>, ciFiles: List<String> = emptyList()): String =
    listOfNotNull(KMP_RULES, COMPOSE_RULES, projectChecks(buildFiles), ciChecks(ciFiles)).joinToString("\n\n")

/**
 * The files, relative to a directory, that say what kind of build lives there. The settings file and the build
 * of the convention plugins are among them: a plugin that every module gets from a convention is named nowhere else.
 */
val BUILD_FILES = listOf(
    "gradle/libs.versions.toml",
    "build.gradle.kts",
    "build.gradle",
    "settings.gradle.kts",
    "settings.gradle",
    "buildSrc/build.gradle.kts",
    "build-logic/build.gradle.kts",
    "build-logic/convention/build.gradle.kts",
)
