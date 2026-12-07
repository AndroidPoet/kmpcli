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
- A composable in `commonMain` gets it with an initializer, `viewModel { MyViewModel() }`, or
  from the project's dependency injection (`koinViewModel()`). A bare `viewModel()` makes the
  class by reflection, which only the JVM has.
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
 * has commented out it does not use. The space before `//` keeps the address of a repository whole. A block
 * comment counts only where it opens a line: `/*` inside a line is as likely a pattern for files (`"**/*.kt"`).
 */
internal fun liveLines(text: String): List<String> {
    var insideBlockComment = false
    return text.lines().map { it.trim().substringBefore(" //") }.filterNot { line ->
        val commented = insideBlockComment || COMMENT_STARTS.any(line::startsWith)
        if (insideBlockComment || line.startsWith("/*")) insideBlockComment = "*/" !in line
        commented
    }
}

private val KMP_MARKERS = listOf("org.jetbrains.kotlin.multiplatform", "kotlin(\"multiplatform\")", "kotlinMultiplatform")

private val MODULE_PATH = Regex("""["'](:[A-Za-z0-9_.:-]+)["']""")

// On the line of an `include` itself the colon may be left out: `include("app")`.
private val INCLUDED_NAME = Regex("""["']([A-Za-z0-9_.:-]+)["']""")
private val INCLUDE_LINE = Regex("""^include\s*[( "']""")

/**
 * The directories, relative to the root of the build, of the modules that a settings file with this [text]
 * includes. A quoted string that starts with `:` is a module's path there, whether `include` spans one line or
 * many; on the line of the `include` a name without the colon is one too. A module whose directory the settings
 * file moves elsewhere is looked for where its path says, and not found.
 */
fun includedModules(text: String): List<String> = liveLines(text)
    .flatMap { line ->
        val quoted = if (INCLUDE_LINE.containsMatchIn(line)) INCLUDED_NAME else MODULE_PATH
        quoted.findAll(line).map { it.groupValues[1].trim(':').replace(':', '/') }
    }
    .filter(String::isNotEmpty)
    .distinct()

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

/**
 * Where the source of the convention plugins is, relative to the root of a build. What a convention sets for every
 * module, such as a plugin it applies or a release build it minifies, is written there and in no build file.
 */
val CONVENTION_SOURCES = listOf(
    "buildSrc/src/main/kotlin",
    "build-logic/src/main/kotlin",
    "build-logic/convention/src/main/kotlin",
    "build-logic/plugins/convention/src/main/kotlin",
)
