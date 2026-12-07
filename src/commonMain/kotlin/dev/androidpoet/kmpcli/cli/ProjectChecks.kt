package dev.androidpoet.kmpcli.cli

/*
 * What a project's own build asks of a change: the checks it names, each with the Gradle task that runs it, and
 * what its libraries and compiler settings mean where no task checks them.
 */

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
    "explicit API mode: a module is in it when its own build file, or a convention plugin it applies, says " +
        "`explicitApi()` or `-Xexplicit-api`. That may be one library module and not the whole build, so look before " +
        "you change one. There the compiler refuses a declaration without a visibility modifier, and a public one " +
        "without its type written out. Make a new declaration `internal` unless another module is to use it; do not " +
        "answer the error by writing `public`"

private const val WARNINGS_AS_ERRORS =
    "warnings are errors (`allWarningsAsErrors`) in each module whose build file, or a convention plugin it applies, " +
        "sets the flag: there a deprecated call or an unused variable you add fails the build, and each target " +
        "compiles on its own, so compile all of them (`./gradlew assemble`). Do not turn the flag off"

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
    COIL to
        "Coil: Coil 3 loads nothing from the network by itself. A module that shows an image from a URL needs one " +
        "network dependency: `coil-network-ktor3`, with a Ktor engine for each target, or `coil-network-okhttp`, " +
        "which is for Android and the JVM only. Without one the image stays empty and the request fails with " +
        "\"Unable to create a fetcher that supports\" and the URL",
    NAVIGATION_3 to
        "Navigation 3: in common code the back stack is made with `rememberNavBackStack(config, ...)`, and every " +
        "`NavKey` class is registered in that `SavedStateConfiguration` under `polymorphic(NavKey::class)`, with " +
        "`subclass(...)` or `subclassesOfSealed<...>()`; the overload without a configuration is for Android only. " +
        "A key that is not registered compiles, and fails when the back stack is serialized: \"Serializer for " +
        "subclass ... is not found in the polymorphic scope of 'NavKey'\". Add a new key where the others are " +
        "registered",
    "app.cash.sqldelight:" to
        "SQLDelight foreign keys: SQLite checks no foreign key until the connection turns that on, so a `REFERENCES` " +
        "or an `ON DELETE CASCADE` in a `.sq` file compiles and may do nothing. Each driver turns it on in its own " +
        "way, and one platform can have it on while another has not. Before you rely on one, read where the project " +
        "makes each driver: `db.setForeignKeyConstraintsEnabled(true)` in `onOpen` of `AndroidSqliteDriver.Callback`, " +
        "`extendedConfig = DatabaseConfiguration.Extended(foreignKeyConstraints = true)` in `onConfiguration` of " +
        "`NativeSqliteDriver`, the property `foreign_keys` set to `\"true\"` for `JdbcSqliteDriver`. Where one is " +
        "missing, say so instead of turning it on unasked: rows already stored may break the rule",
    "navigation-compose" to
        "Navigation Compose: where routes are `@Serializable` classes, a property of a route may be a number, a " +
        "`Boolean`, a `String`, an enum, or a list or array of those. Any other type (a data class of your own) " +
        "compiles, and fails when the `NavHost` builds its graph: \"... could not find any NavType for argument " +
        "...\". Pass an id and load the rest where the screen's view model is. Where the project already passes " +
        "such a type, it has a `NavType` for it: give that as `typeMap` both to `composable<Route>(typeMap = ...)` " +
        "and, in a view model, to `savedStateHandle.toRoute<Route>(typeMap)`",
    "hilt-android" to HILT,
    "dagger.hilt.android" to HILT,
    "play-services-ads\"" to ADMOB,
    "play-services-ads:" to ADMOB,
    "material-icons-extended" to MATERIAL_ICONS,
    "materialIconsExtended" to MATERIAL_ICONS,
    "androidx.baselineprofile" to
        "Baseline profile: `baseline-prof.txt` under `src/<variant>/generated/baselineProfiles` is written by " +
        "`./gradlew :app:generateBaselineProfile`; do not edit it by hand. That task runs instrumentation tests, " +
        "so it needs a rooted device or emulator, a Gradle Managed Device with the `aosp` image, or a device with " +
        "Android 13 or later (Macrobenchmark 1.2.0 or later). Where the build sets " +
        "`automaticGenerationDuringBuild = true`, every `assembleRelease` starts those tests as well; with no " +
        "device, pass `-Pandroid.baselineProfile.automaticGenerationDuringBuild=false`. The profile is installed " +
        "for release builds only, so a debug build shows nothing of it",
    "firebase-messaging" to NOTIFICATIONS,
    "kmpnotifier" to NOTIFICATIONS,
    "leakcanary-android" to
        "LeakCanary: keep `leakcanary-android` on `debugImplementation` and write no code for it. It crashes " +
        "during initialization in an APK that is not debuggable, so `implementation`, or a source set every " +
        "build type shares, compiles and runs in debug and stops the release app at launch",
    // The name alone, because a catalog may give the group and the name apart.
    "\"app-update" to IN_APP_UPDATES,
    ":app-update" to IN_APP_UPDATES,
    "androidx.biometric" to
        "Biometric: `PromptInfo.Builder.build()` throws `IllegalArgumentException` when the app runs, not when it " +
        "compiles. Without `DEVICE_CREDENTIAL` among the allowed authenticators `setNegativeButtonText()` is " +
        "required; with it, that call is an error. `DEVICE_CREDENTIAL` alone, and `BIOMETRIC_STRONG or " +
        "DEVICE_CREDENTIAL`, are not supported on Android 10 (API 29) and lower, so a prompt that works on a new " +
        "emulator can fail on an older phone. Before you show the prompt, give `BiometricManager.canAuthenticate()` " +
        "the same authenticators, and handle `BIOMETRIC_ERROR_NONE_ENROLLED`",
    "androidx.media3" to
        "Media3: call `release()` on a player that is no longer needed, or it keeps decoders other apps need, and " +
        "use a player from one thread, the main thread in nearly every case. For playback that goes on in the " +
        "background, the `MediaSessionService` is declared in the manifest with " +
        "`android:foregroundServiceType=\"mediaPlayback\"` and the `androidx.media3.session.MediaSessionService` " +
        "intent filter, the app declares the `FOREGROUND_SERVICE` and `FOREGROUND_SERVICE_MEDIA_PLAYBACK` " +
        "permissions, and `onDestroy()` releases the player and the session. With the type or the permission " +
        "missing the app compiles, and an app that targets Android 14 crashes when the service calls " +
        "`startForeground()`",
    "isMinifyEnabled = true" to R8,
    "isMinifyEnabled=true" to R8,
    // Groovy.
    "minifyEnabled true" to R8,
    "core-splashscreen" to
        "Splash screen: call `installSplashScreen()` in the starting activity before `super.onCreate()`; that " +
        "call is what puts the app's own theme back. The manifest gives that activity a theme whose parent is " +
        "`Theme.SplashScreen`, and the theme must set `postSplashScreenTheme` and " +
        "`windowSplashScreenAnimatedIcon`. The icon is a vector drawable that is cut to a circle: 288x288 dp " +
        "with the picture inside a circle of 192 dp, or 240x240 dp inside 160 dp when it has an icon " +
        "background. A larger picture compiles and is shown with its edges cut off. " +
        "`setKeepOnScreenCondition` is evaluated before each frame is drawn: read a value there, and do no " +
        "work in it",
    "user-messaging-platform" to
        "Consent (UMP): call `requestConsentInfoUpdate()` at every app launch, and request an ad only where " +
        "`canRequestAds()` is true. It is false until that call has been made, and a consent value the app kept " +
        "itself may be out of date. An ad requested without the check compiles and shows on your own device; what " +
        "is missing is the consent of the users who must be asked. Where `privacyOptionsRequirementStatus` is " +
        "`REQUIRED`, keep a visible control that calls `showPrivacyOptionsForm()`, and hide it otherwise. To see " +
        "the form, set `DEBUG_GEOGRAPHY_EEA` in a debug build (debug settings work on test devices only); " +
        "`reset()` and the test device ids stay out of the release build",
    "com.android.billingclient" to
        "Play Billing: a purchase that is not acknowledged within three days is refunded by Google Play and what " +
        "it bought is taken away; code that forgets it compiles and passes a test purchase. Where a purchase is " +
        "granted, and only when its state is `PURCHASED` (not `PENDING`), acknowledge it (`acknowledgePurchase()`, " +
        "after a look at `isAcknowledged`) or, for a consumable, consume it (`consumeAsync()`). Call " +
        "`queryPurchasesAsync()` when the client connects and in `onResume()`, so that a purchase finished while " +
        "the app was closed is handled too",
    "purchases-kmp" to
        "RevenueCat: before 3.0.0 the version of purchases-kmp is written `X+Y`, and the iOS app must link " +
        "`PurchasesHybridCommon` (with the `-ui` artifact also `PurchasesHybridCommonUI`) at exactly `Y`, by Swift " +
        "Package Manager or CocoaPods. A new version in Gradle alone builds for Android and fails only when iOS " +
        "links, so change both together and build the iOS app. From 3.0.0 the library brings the iOS side itself: " +
        "moving up to it, take those two native dependencies out of the iOS project",
    COROUTINES to
        "Coroutines: on the desktop target nothing provides `Dispatchers.Main` until `kotlinx-coroutines-swing` is " +
        "among the dependencies of its source set (`jvmMain` or `desktopMain`), and this build does not name it. " +
        "Code that uses `Dispatchers.Main` or a view model's `viewModelScope` compiles for every target and works " +
        "on Android and iOS; on desktop it throws `IllegalStateException` (\"Module with the Main dispatcher is " +
        "missing\") when it first runs. Add `org.jetbrains.kotlinx:kotlinx-coroutines-swing` there at the version " +
        "of kotlinx-coroutines-core, and run the desktop app",
    DATETIME to
        "kotlinx-datetime on the web: a module with a `js` or `wasmJs` target has only the system time zone there " +
        "until it adds `npm(\"@js-joda/timezone\", ...)` to that source set and declares the module in Kotlin " +
        "(`@JsModule(\"@js-joda/timezone\") external object ...`, kept in a `val`). Code that names another zone " +
        "(`TimeZone.of(\"Europe/Berlin\")`) compiles for every target and fails only in the browser. Look for " +
        "`js-joda` in the project before you name a zone in code that such a target runs",
    "cafe.adriel.voyager" to
        "Voyager: on Android every `Screen` on the stack is saved in a Bundle, so each constructor parameter and " +
        "each property of a `Screen` has to be Java `Serializable`, or the screen `Parcelable`. A `Context`, a " +
        "repository or a model that is neither compiles, and fails when the app goes to the background, not when " +
        "the screen opens. Pass an id and load the rest in the `ScreenModel`; get a dependency inside `Content()`, " +
        "not as a property with `by inject()`. A model in `commonMain` needs an `expect interface` whose Android " +
        "`actual` is `java.io.Serializable`. A screen that is on one `Navigator` more than once, or is an anonymous " +
        "or local class, sets `override val key = uniqueScreenKey`",
    "androidx.paging" to PAGING,
    "app.cash.paging" to PAGING,
    "0.6.x-compat" to
        "kotlinx-datetime: the version ends in `-0.6.x-compat`, the build that still has `kotlinx.datetime.Instant` " +
        "and `kotlinx.datetime.Clock` for libraries compiled against them. Keep the suffix when you raise the " +
        "version: without it this project's own code can still compile, and such a library fails when it runs with a " +
        "`ClassNotFoundException` for one of the two. In new code use `kotlin.time.Instant` and `kotlin.time.Clock`; " +
        "`toStdlibInstant()` and `toDeprecatedInstant()` convert where a library asks for the other type",
    "co.touchlab:kermit" to KERMIT,
    "\"kermit\"" to KERMIT,
    "io.github.aakira:napier" to NAPIER,
    "\"napier\"" to NAPIER,
    "com.jakewharton.timber" to
        "Logging: this build has Timber. Log with it (`Timber.d(\"…\")`, `Timber.e(throwable, \"…\")`), not with " +
        "`println` or `android.util.Log`. Nothing is logged until a tree is planted, so keep the " +
        "`Timber.plant(Timber.DebugTree())` of the `Application` class. Timber is an Android library: in a " +
        "multiplatform module it can be called from `androidMain` only",
    "kotlinx-collections-immutable" to
        "Immutable collections: this build has kotlinx-collections-immutable. Type a collection in UI state or in " +
        "the parameters of a composable as `ImmutableList`, `ImmutableSet` or `ImmutableMap`, and convert where the " +
        "state is made (`toImmutableList()`; `persistentListOf()` for a literal). The Compose compiler takes these " +
        "as stable and a plain `List`, `Set` or `Map` as unstable. Do not hand one of them to a composable beside " +
        "the other for the same state, and do not convert inside a composable: that makes a new list at each " +
        "recomposition",
    "app.cash.turbine" to
        "Turbine: test a `Flow` with `flow.test { … }` and take each value with `awaitItem()`. An event the block " +
        "leaves unread fails the test, so end with `awaitComplete()` where the flow ends, or with " +
        "`cancelAndIgnoreRemainingEvents()` where it does not. A `StateFlow` never completes, gives its current " +
        "value as the first item, and drops a value equal to the one before: do not wait for an item per assignment",
    "io.mockk" to
        "MockK: it runs on the JVM and on Android only. A test that uses it belongs in a JVM or Android test source " +
        "set; in `commonTest` it stops the tests of the other targets from compiling, so write a fake by hand " +
        "there. Stub and verify a `suspend` function with `coEvery` and `coVerify`, and a call that is not " +
        "stubbed throws unless the mock is made with `relaxed = true`",
    "firebase-crashlytics" to CRASHLYTICS,
    "firebase.crashlytics" to CRASHLYTICS,
    "androidx.datastore" to
        "DataStore: one instance for each file in the whole process. Make it once (a single in the dependency graph, " +
        "or a top-level `val`), never in a composable or in a function that is called more than once. A second " +
        "instance on the same file throws \"There are multiple DataStores active for the same file\" when it is " +
        "first used",
    "ktor-client" to
        "Ktor: `HttpClient()` looks for its engine when it is created. Each target needs an engine dependency in its " +
        "own source set (OkHttp on Android and the JVM, Darwin on iOS, Js on the web); a target without one compiles, " +
        "and fails there with \"Failed to find HTTP client engine implementation\"",
    "io.insert-koin" to
        "Koin: a definition that is missing fails when the app starts, not when it compiles. Where the project has a " +
        "test that calls `verify()` (`checkModules()` in older code), run it after you change a Koin module; say so " +
        "if it has none. `verify()` is JVM only, so look for it in a JVM or Android test source set, not in `commonTest`",
    "androidx.room" to
        "Room: a changed entity needs a higher database version and a migration (or an `AutoMigration`); the same " +
        "version with another schema fails when the app opens a database it made before. Where the build exports " +
        "schemas (`room { schemaDirectory(...) }`), build the module and commit the schema file it writes",
    KSP to
        "KSP: in a Kotlin Multiplatform module a processor is added for each target by name, as " +
        "`add(\"kspAndroid\", ...)` and `add(\"kspIosArm64\", ...)`, with `kspJvmTest` and the like for tests; a " +
        "plain `ksp(...)` is a build error there since KSP 2.3.12. A target left without the processor has no " +
        "generated code, which shows only when that target is built, so add it for every target the module declares. " +
        "`./gradlew :<module>:dependencies | grep ksp` lists the names",
)

/** The plugin whose note is true only of a Kotlin Multiplatform module; in an Android one `ksp(...)` is right. */
private const val PAGING =
    "Paging: end the `Flow<PagingData>` with `.cachedIn(viewModelScope)` where the view model makes it. Without that " +
        "it works until the flow is collected a second time (the screen comes back, the device turns), and then " +
        "throws \"Attempt to collect twice from pageEventFlow\". `pagingSourceFactory` makes a new `PagingSource` on " +
        "every call: one kept in a `val` and returned again throws \"An instance of PagingSource was re-used\" at " +
        "the first refresh"

private const val HILT =
    "Hilt: nothing is injected into an Android class that lacks `@AndroidEntryPoint`. A new `Activity`, `Fragment`, " +
        "`Service` or `BroadcastReceiver` with an `@Inject lateinit var` compiles without the annotation and fails " +
        "when it runs: the field was never set. An annotated fragment in an activity without it fails with \"Hilt " +
        "Fragments must be attached to an @AndroidEntryPoint Activity\". Annotate the class and the activity that " +
        "hosts it. A view model that `hiltViewModel()` makes needs `@HiltViewModel` and an `@Inject constructor`; " +
        "without them it also compiles, and cannot be created when the screen opens"

private const val KERMIT =
    "Logging: this build has Kermit. Log with it (`Logger.d { \"…\" }`, `Logger.e(throwable) { \"…\" }`; " +
        "`Logger.withTag(\"Tag\")` gives a logger with a tag), not with `println` or `android.util.Log`: Kermit " +
        "works in `commonMain`, writes to the log of the target the code runs on, and does not build the message " +
        "of a severity that is turned off"
private const val NAPIER =
    "Logging: this build has Napier. Log with it (`Napier.d(\"…\")`, `Napier.e(\"…\", throwable)`), not with " +
        "`println` or `android.util.Log`: Napier works in `commonMain`. Nothing is logged until " +
        "`Napier.base(DebugAntilog())` has run, so keep that call where each target starts"
private const val CRASHLYTICS =
    "Crashlytics: an exception the code catches is not reported. Where a caught one should be seen, pass it to " +
        "`recordException()` instead of only logging it. Put nothing that identifies a user (name, e-mail, token) " +
        "in `log()` or in a custom key. The Crashlytics Gradle plugin uploads the R8 mapping file of a minified " +
        "build: keep the plugin on the app module, or the stack traces of the release build arrive obfuscated"
private const val ADMOB =
    "AdMob: a debug build shows test ads only. Clicking the app's own live ads while you test risks the account " +
        "being flagged for invalid activity, and nothing in the build stops it. Keep the real ad unit ids out of " +
        "the debug build: use Google's demo ad units there (they begin `ca-app-pub-3940256099942544/`), or register " +
        "the device with `RequestConfiguration.Builder.setTestDeviceIds()`. Do not load or tap a live ad to check " +
        "your work, and do not let a demo id or a test device id reach the release build"

private const val MATERIAL_ICONS =
    "Material icons: `material-icons-extended` holds the full icon set, is very large, and gets no more updates. " +
        "On Android only R8 takes out the icons the app does not use (`isMinifyEnabled = true` in the release " +
        "build); without it every icon ships, which compiles and runs and shows only in the size of the app. Use " +
        "the icons the library has. For one it lacks, no newer version will have it: add the icon as a vector " +
        "drawable (a Material Symbols XML from Google Fonts, in `composeResources/drawable` or `res/drawable`) " +
        "and leave the dependency as it is. In `composeResources` the XML may not refer to an Android resource, " +
        "so take out a `?attr/` or `@color/` value"
private const val NOTIFICATIONS =
    "Notifications: on Android 13 and later the notifications of a newly installed app are off until the user " +
        "grants `POST_NOTIFICATIONS`, a runtime permission. Declare it in the manifest (Firebase Messaging 23.0.6 " +
        "and later declares it for you) and request it from the app. Until it is granted a notification is " +
        "posted without an error and nothing is shown, and a device where it was granted before will not show " +
        "you that. Ask at a moment that explains the notification (the user has just turned a reminder on), " +
        "not at first launch"
private const val IN_APP_UPDATES =
    "In-app updates: Google Play does not restart the app after a flexible update. When the install status " +
        "is `DOWNLOADED`, offer the restart and call `completeUpdate()`; check for that status, and for an " +
        "immediate update left in `DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS`, in `onResume()` as well. An update " +
        "is offered only to an account that owns the app, to a build with the application ID and signing key of " +
        "the version on Google Play, and only to a higher version code: test it with internal app sharing, and " +
        "do not read \"no update\" in a debug build as proof that the code works"
private const val R8 =
    "R8: this build minifies its release variant (`isMinifyEnabled = true`), and the debug variant is not " +
        "minified. R8 removes code that nothing refers to and shortens the names of classes, fields and methods, " +
        "so code reached by reflection or by name (a Gson model, a class named in a string) works in debug and " +
        "can fail in release alone. After you add a library or such code, build and run the release variant. " +
        "Where it fails, write a narrow rule (`-keepclassmembers` for the fields or the constructor in question) " +
        "in the file the build's `proguardFiles` names; a rule that keeps a whole package is for finding the " +
        "fault, not for shipping"
private const val KSP = "com.google.devtools.ksp"
private const val NAVIGATION_3 = "navigation3"
private const val DATETIME = "kotlinx-datetime"
private const val COROUTINES = "kotlinx-coroutines"
private const val COIL = "io.coil-kt.coil3"

/** A `js` or `wasmJs` target as a build file declares it: `js {`, `js(IR)`, `wasmJs()`. Not `nodejs {`. */
private val WEB_TARGET = Regex("""\b(js|wasmJs)\s*[({]""")

/** What is said only in a Kotlin Multiplatform build: in an Android-only one the same library asks for nothing. */
private val MULTIPLATFORM_ONLY = setOf(KSP, NAVIGATION_3, DATETIME, COROUTINES)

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
private val NOTE_STARTS =
    listOf(
        "Ktor:",
        "Koin:",
        "Room:",
        "KSP:",
        "Navigation 3:",
        "Coil:",
        "DataStore:",
        "Crashlytics:",
        "Turbine:",
        "MockK:",
        "Logging:",
        "Immutable collections:",
        "Paging:",
        "Coroutines:",
        "Material icons:",
        "Baseline profile:",
        "Notifications:",
        "LeakCanary:",
        "In-app updates:",
        "Biometric:",
        "Media3:",
        "R8:",
        "Splash screen:",
        "Consent (UMP):",
        "Play Billing:",
        "RevenueCat:",
        "AdMob:",
        "Hilt:",
        "Navigation Compose:",
        "Voyager:",
        "SQLDelight foreign keys:",
        "kotlinx-datetime:",
        "kotlinx-datetime on the web:",
        "kotlinx.serialization:",
        "explicit API mode:",
        "warnings are errors",
    )

/**
 * The linters that a project with these [buildFiles] (their text) names, as a section that tells
 * the agent to run them, or null when it names none. A rule the agent is only told about may be
 * skipped; a command it is told to run fails.
 */
fun projectChecks(buildFiles: List<String>): String? {
    val lines = buildFiles.flatMap(::liveLines)
    val (notes, checks) = CHECK_MARKERS
        .filter { (marker, _) -> marker !in MULTIPLATFORM_ONLY || buildFiles.any(::isKmpBuild) }
        // A build that already names one of Coil's network artifacts has nothing to be told about them.
        .filter { (marker, _) -> marker != COIL || lines.none { "coil-network" in it } }
        // The web note is for a build with a web target that has not yet added the time zones.
        .filter { (marker, _) -> marker != DATETIME || (lines.any(WEB_TARGET::containsMatchIn) && lines.none { "js-joda" in it }) }
        // The main dispatcher is missing only from a Compose desktop app that has not added the Swing one.
        .filter { (marker, _) ->
            marker != COROUTINES || (lines.any { "compose.desktop" in it } && lines.none { "coroutines-swing" in it })
        }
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
        "## What this project's build means for your change\n\nNo task checks these. A mistake here " +
            "compiles, and shows when the app runs or after it ships:\n\n" + notes.joinToString("\n") { "- $it" }
    }
    return listOfNotNull(checkSection, noteSection).takeIf { it.isNotEmpty() }?.joinToString("\n\n")
}
