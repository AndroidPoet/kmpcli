package dev.androidpoet.kmpcli.cli

/**
 * What `kmpcli rules` prints, and what an agent is given when its thread works in a Kotlin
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

## Source sets

- Code goes in `commonMain` unless it needs a platform API. `commonMain` never imports `java.*`,
  `android.*`, `platform.*` or a library that is not multiplatform.
- For a platform capability, declare an interface in `commonMain` and implement it per platform,
  handed over by dependency injection. Use `expect`/`actual` for small functions and factories,
  not for whole classes.
- Use the default hierarchy (`iosMain`, `appleMain`, `nativeMain`); do not wire `dependsOn` by hand.
- Before adding a library to `commonMain`, check that it publishes every target the module
  declares. Do not add or remove a target unless you were asked to.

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
- Use Material 3. Previews are `private`.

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

## Done means

- The module compiles for every target it declares, not only the one you looked at. On macOS,
  compile iOS too: `./gradlew :<module>:compileKotlinIosSimulatorArm64`.
- Its tests pass, and the project's linters (ktlint, detekt) pass if the project has them.
- You say which commands you ran and what they printed. If you could not run one, say so.
""".trim()

private val KMP_MARKERS = listOf("org.jetbrains.kotlin.multiplatform", "kotlin(\"multiplatform\")", "kotlinMultiplatform")

/** Whether a Gradle build file or version catalog with this [text] belongs to a Kotlin Multiplatform build. */
fun isKmpBuild(text: String): Boolean = KMP_MARKERS.any { it in text }

/** The files, relative to a directory, that say whether a Kotlin Multiplatform build lives there. */
val KMP_BUILD_FILES = listOf("gradle/libs.versions.toml", "build.gradle.kts", "build.gradle")
