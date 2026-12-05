package dev.androidpoet.kmpcli.cli

/*
 * What a project's CI runs, read from its configuration: the commands a change has to pass, without the ones
 * that ship something.
 */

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
