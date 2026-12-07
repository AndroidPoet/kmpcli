#!/bin/sh
# End-to-end check of the interactive prompt, typed on a pseudo-terminal, against a scripted agent.
# Usage: scripts/e2e-prompt.sh <kmpcli binary>
set -u
bin=$(cd "$(dirname "$1")" && pwd)/$(basename "$1")
here=$(cd "$(dirname "$0")" && pwd)
tmp=$(mktemp -d /tmp/kmpcli-e2e.XXXXXX); tmp=$(cd "$tmp" && pwd -P)
# The agent's command lines are kept, to see what each of its processes was started with.
printf '#!/bin/sh\necho "$@" >> "%s/started"\nexec "%s/fake-edit-agent.sh" "$@"\n' "$tmp" "$here" > "$tmp/agent"
chmod +x "$tmp/agent"
export KMPCLI_HOME="$tmp/home" KMPCLI_AGENT="$tmp/agent" NO_COLOR=1 KMPCLI_NOTIFY=off
fails=0
check() { if eval "$2"; then echo "ok    $1"; else echo "FAIL  $1"; fails=$((fails + 1)); fi; }

mkdir "$tmp/work"; cd "$tmp/work"
# A prompt is typed when the one before it is done; a command, when its answer is on screen.
screen=$(python3 "$here/pty-session.py" "$bin" \
    '› ' 'echo pasted > one\necho too > two\n' \
    'done' 'echo continued; \\n' \
    '… ' 'echo more\n' \
    'done' '/src/Main.kt has a bug\n' \
    'done' '/tmp is full\n' \
    'done' '/dif\n' \
    'unknown command' '/help\n' \
    'before the last turn' '/undo 2\n' \
    'nothing after it' '/mode fast\n' \
    'is not a mode' '/mode full-access\necho never > sent\n' \
    'nothing was sent' '/model\n' \
    'model is' '/model opus\n' \
    'model opus' 'true\n' \
    'done' '/quit\n')
status=$?
shown=$("$bin" show)

check "the session ended by itself" '[ "$status" = 0 ] && echo "$screen" | grep -q "/quit"'
check "lines pasted together are one prompt" 'echo "$shown" | grep -A1 "^› echo pasted > one$" | grep -q "^echo too > two$"'
check "a line ending with a backslash goes on in the next" 'echo "$shown" | grep -A1 "^› echo continued;$" | grep -q "^echo more$"'
check "and the next line is asked for" 'echo "$screen" | grep -q "… "'
check "a line that starts with a path is a prompt" 'echo "$shown" | grep -q "^› /src/Main.kt has a bug$"'
check "and so is one whose first word is a directory that exists" 'echo "$shown" | grep -q "^› /tmp is full$"'
check "a mistyped command is not sent to the agent" 'echo "$screen" | grep -q "unknown command /dif" && ! echo "$shown" | grep -q "^› /dif"'
check "/help lists the commands and is not sent" 'echo "$screen" | grep -q "^/undo  *put the files back" && ! echo "$shown" | grep -q "^› /help"'
check "a command that takes nothing says so when given something" 'echo "$screen" | grep -q "^/undo takes nothing after it" && ! echo "$shown" | grep -q "^› /undo"'
check "a mode that does not exist is named" 'echo "$screen" | grep -q "^fast is not a mode; choose one of: supervised, auto-edit, full-access"'
check "a command pasted with more lines is not run and not sent" 'echo "$screen" | grep -q "a command takes one line, and 2 came together" && ! echo "$shown" | grep -q "never" && [ ! -e sent ]'
check "five prompts made five turns" '[ "$(echo "$shown" | grep -c "^ran it$")" = "5" ]'
check "/model shows the model" 'echo "$screen" | grep -q "model is the agent.s default"'
check "/model starts the agent again with the new model" '[ "$(grep -c stream-json "$tmp/started")" = "2" ] && tail -1 "$tmp/started" | grep -q -- "--model opus"'
check "and it goes on with the same conversation" 'tail -1 "$tmp/started" | grep -q -- "--resume fake-session"'

# A thread in a Kotlin Multiplatform project gives the agent the rules; any other thread does not.
check "outside a Kotlin Multiplatform project the agent gets no rules" '! grep -q -- "--append-system-prompt" "$tmp/started"'
mkdir -p "$tmp/kmp/shared"; echo 'plugins { kotlin("multiplatform") }' > "$tmp/kmp/build.gradle.kts"
(cd "$tmp/kmp/shared" && echo true | "$bin" >/dev/null 2>&1)
check "inside one, also from a module's directory, it gets them" 'grep -q -- "--append-system-prompt # Building a Kotlin Multiplatform app" "$tmp/started"'
check "without Compose in the build it gets no Compose rules" '! grep -q "^# Writing Compose code" "$tmp/started"'
echo 'plugins { id("org.jetbrains.compose") }' > "$tmp/kmp/shared/build.gradle.kts"
(cd "$tmp/kmp/shared" && echo true | "$bin" >/dev/null 2>&1)
check "with Compose it gets every Compose rule too" 'grep -q "^# Writing Compose code" "$tmp/started" && grep -q "ModifierComposed" "$tmp/started"'
: > "$tmp/started"
(cd "$tmp/kmp" && echo true | KMPCLI_RULES=off "$bin" >/dev/null 2>&1)
check "KMPCLI_RULES=off leaves them out" '[ -s "$tmp/started" ] && ! grep -q -- "--append-system-prompt" "$tmp/started"'
: > "$tmp/started"
echo 'plugins { id("io.gitlab.arturbosch.detekt") }' >> "$tmp/kmp/build.gradle.kts"
(cd "$tmp/kmp/shared" && echo true | "$bin" >/dev/null 2>&1)
check "a project that names a linter gets the command that runs it" 'grep -q "^## This project.s checks" "$tmp/started" && grep -q "gradlew detekt" "$tmp/started"'
check "and no word about flavors when no task is named for a variant" '! grep -q "product flavors" "$tmp/started"'
: > "$tmp/started"
echo 'plugins { id("app.cash.paparazzi") }' >> "$tmp/kmp/build.gradle.kts"
(cd "$tmp/kmp/shared" && echo true | "$bin" >/dev/null 2>&1)
check "a screenshot check comes with where a product flavor goes in its task" 'grep -q "verifyPaparazziDebug" "$tmp/started" && grep -q "verifyPaparazziFreeDebug" "$tmp/started"'
: > "$tmp/started"
printf '[plugins]\nkmpLibrary = { id = "com.android.kotlin.multiplatform.library" }\nsqldelight = { id = "app.cash.sqldelight" }\n' > "$tmp/kmp/libs.toml"
mkdir "$tmp/kmp/gradle"; mv "$tmp/kmp/libs.toml" "$tmp/kmp/gradle/libs.versions.toml"
(cd "$tmp/kmp/shared" && echo true | "$bin" >/dev/null 2>&1)
check "plugins named only in the version catalog bring their checks" 'grep -q "verifySqlDelightMigration" "$tmp/started" && grep -q "also applies .com.android.lint." "$tmp/started"'
: > "$tmp/started"
mkdir "$tmp/kmp/other"; echo 'rootProject.name = "other"' > "$tmp/kmp/other/settings.gradle.kts"
(cd "$tmp/kmp/other" && echo true | "$bin" >/dev/null 2>&1)
check "a build file above the root of a build says nothing about it" '[ -s "$tmp/started" ] && ! grep -q -- "--append-system-prompt" "$tmp/started"'
echo 'rootProject.name = "kmp"' > "$tmp/kmp/settings.gradle.kts"
(cd "$tmp/kmp/shared" && echo true | "$bin" >/dev/null 2>&1)
check "and a module below the root still gets what the root names" 'grep -q "gradlew detekt" "$tmp/started"'
: > "$tmp/started"
mkdir -p "$tmp/kmp/build-logic/convention"
echo 'dependencies { compileOnly("com.diffplug.spotless:spotless-plugin-gradle:7.0.0") }' > "$tmp/kmp/build-logic/convention/build.gradle.kts"
echo 'plugins { id("com.autonomousapps.build-health") version "3.0.0" }' >> "$tmp/kmp/settings.gradle.kts"
(cd "$tmp/kmp/shared" && echo true | "$bin" >/dev/null 2>&1)
check "a plugin named only in the settings file brings its check" 'grep -q "gradlew buildHealth" "$tmp/started"'
check "and so does one named only where the convention plugins are built" 'grep -q "gradlew spotlessCheck" "$tmp/started"'
: > "$tmp/started"
mkdir "$tmp/new"; (cd "$tmp/new" && echo true | KMPCLI_RULES=on "$bin" >/dev/null 2>&1)
check "KMPCLI_RULES=on gives both sets in a directory with no build files" 'grep -q -- "--append-system-prompt # Building a Kotlin Multiplatform app" "$tmp/started" && grep -q "^# Writing Compose code" "$tmp/started"'
check "kmpcli rules prints both rule sets" '"$bin" rules | grep -q "^## Done means" && "$bin" rules | grep -q "DefaultsVisibility"'

mkdir -p "$tmp/kmp/.github/workflows"
printf 'jobs:\n  check:\n    steps:\n      - run: ./gradlew detektAll :shared:allTests\n      - run: ./gradlew publish\n' > "$tmp/kmp/.github/workflows/ci.yml"
: > "$tmp/started"
(cd "$tmp/kmp/shared" && echo true | "$bin" >/dev/null 2>&1)
check "a project with a workflow gets the Gradle commands its CI runs" 'grep -q "^## What CI runs" "$tmp/started" && grep -q "gradlew detektAll :shared:allTests" "$tmp/started"'
check "and not the one that publishes" '! grep -q "gradlew publish" "$tmp/started"'
check "kmpcli rules prints them there too" '(cd "$tmp/kmp/shared" && "$bin" rules) | grep -q "gradlew detektAll :shared:allTests"'
rm -rf "$tmp/kmp/.github"
# The workflows are at the root of the repository, which a build may be below; in a worktree .git is a file.
mkdir -p "$tmp/repo/.git" "$tmp/repo/.github/workflows" "$tmp/repo/app" "$tmp/tree/.circleci"
echo '      - run: ./gradlew :app:jvmTest' > "$tmp/repo/.github/workflows/ci.yml"
echo 'plugins { kotlin("multiplatform") }' > "$tmp/repo/app/build.gradle.kts"; : > "$tmp/repo/app/settings.gradle.kts"
check "a build below the root of its repository gets that repository's workflows" '(cd "$tmp/repo/app" && "$bin" rules) | grep -q "gradlew :app:jvmTest"'
echo 'gitdir: /somewhere' > "$tmp/tree/.git"; echo '          command: ./gradlew check' > "$tmp/tree/.circleci/config.yml"
check "CircleCI's configuration is read too, also where .git is a file" '(cd "$tmp/tree" && "$bin" rules) | grep -q "gradlew check"'
check "inside a project it ends with that project's checks" '(cd "$tmp/kmp/shared" && "$bin" rules) | grep -q "verifySqlDelightMigration"'
echo 'include(":shared", ":server")' >> "$tmp/kmp/settings.gradle.kts"; mkdir "$tmp/kmp/server"
echo 'plugins { id("app.cash.licensee") }' > "$tmp/kmp/server/build.gradle.kts"
check "at the root it has the checks that only a module's build file names" '(cd "$tmp/kmp" && "$bin" rules) | grep -q "gradlew licensee"'
check "and inside one module, not those of the module next to it" '! (cd "$tmp/kmp/shared" && "$bin" rules) | grep -q "gradlew licensee"'
echo 'include("tools")' >> "$tmp/kmp/settings.gradle.kts"; mkdir "$tmp/kmp/tools"
echo 'plugins { id("com.dropbox.dependency-guard") }' > "$tmp/kmp/tools/build.gradle.kts"
check "a module included without the colon is read too" '(cd "$tmp/kmp" && "$bin" rules) | grep -q "gradlew dependencyGuard"'
mkdir -p "$tmp/kmp/build-logic/convention/src/main/kotlin/conventions"
echo 'release { isMinifyEnabled = true }' > "$tmp/kmp/build-logic/convention/src/main/kotlin/conventions/Release.kt"
check "what only the source of a convention plugin sets is read too" '(cd "$tmp/kmp" && "$bin" rules) | grep -q "^- R8:"'
check "and outside one it has no such section" '! "$bin" rules | grep -q "This project.s checks"'

"$bin" stop --all >/dev/null 2>&1
rm -rf "$tmp"
[ "$fails" = 0 ] && echo "all passed" || { echo "$fails failed"; exit 1; }
