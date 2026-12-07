# kmpcli

Build Kotlin Multiplatform apps with coding agents, from the command line. kmpcli lets an agent
hand work to other agent threads, run them side by side, and read back exactly what each one did,
and it gives every thread in a KMP project the rules for building one well. One native binary,
written in Kotlin Multiplatform itself (no JVM, no Node).

An agent that builds an app alone works on one thing at a time, has nothing to fall back on when
a step goes wrong, and tends to write Android code where shared code was asked for. With kmpcli:

- **Threads know how a KMP app is built.** In a Kotlin Multiplatform project every thread starts
  with a rule set: project structure (it asks you whether you want one module or several before it
  creates an app), what belongs in `commonMain`, the version catalog, architecture, coroutines,
  tests, and what "done" means (it compiles for every target, the iOS framework links, and the
  Swift that calls it still builds). In a Compose project it also gets all 43 Compose Rules
  checks. `kmpcli rules` prints both.
- **Split the work.** Start one thread per task with `kmpcli -d`; each returns at once and keeps
  running in a background service, also after the session that started it has ended.
- **Keep threads apart.** `-w` gives a thread its own git worktree and branch, so three threads
  can change the same repository without touching each other's files.
- **Know when it is done.** `kmpcli ls --json` is one line of JSON with every thread's state; a
  foreground run exits 0 if the turn completed and 1 if it did not.
- **Check the result, not the claim.** `kmpcli diff <id>` is what the thread really changed;
  `kmpcli show <id>` is everything it said and ran.
- **Take a bad turn back.** Every turn is checkpointed, and `kmpcli undo <id>` restores the files.
- **Ship it.** `kmpcli commit <id>` and `kmpcli pr <id>` turn a thread's work into a commit or a
  pull request.

A person can use all of it by hand too: run `kmpcli` and type. It works in any repository; the
KMP rules apply only where the build is Kotlin Multiplatform.

## Install

macOS on Apple silicon. Needs JDK 17+ for the build, the Xcode command line tools, and
[Claude Code](https://claude.com/claude-code) (`claude`) on `PATH`, logged in.

```
git clone https://github.com/AndroidPoet/kmpcli && cd kmpcli
./gradlew install             # builds the release binary and copies it to ~/.local/bin/kmpcli
kmpcli --version
```

kmpcli has no account and no key of its own: it runs the agent you already have, with the login
that agent already has.

## Teach your agent

kmpcli carries its own instructions for agents. Save them as a skill and the agent knows when and
how to use it:

```
mkdir -p ~/.claude/skills/kmpcli && kmpcli skill > ~/.claude/skills/kmpcli/SKILL.md
```

For an agent that has no skills, paste the output of `kmpcli skill` into its instructions file
(`AGENTS.md`, `CLAUDE.md`) instead.

## The rules

kmpcli looks at the build files of the thread's directory and of the directories above it, up
to the root of the build (the version catalog, `build.gradle.kts`, `build.gradle`, the settings
file, and the build file of `buildSrc` or `build-logic`), at the Kotlin source of the convention
plugins there, and at the build file of each module below the thread's directory that the
settings file includes. It gives the agent the rules that fit:

| The build uses | The thread is given |
| --- | --- |
| Kotlin Multiplatform | the KMP rules |
| Compose (Multiplatform or Jetpack) | the Compose rules |
| both | both |
| neither | nothing |

```
kmpcli rules                  # read them
kmpcli rules > AGENTS.md      # or hand them to an agent kmpcli does not start
cd my-app && kmpcli rules     # inside a project: the same, and that project's checks at the end
KMPCLI_RULES=off kmpcli ...   # a thread without them
KMPCLI_RULES=on kmpcli ...    # a thread with both sets, whatever the directory holds
```

A new app has no build files yet, so nothing tells kmpcli what it will be. Start its first
thread with `KMPCLI_RULES=on`; once the build files exist, later threads get the rules by
themselves.

**KMP rules.** The project's own conventions come first. Then:

- *Project structure.* An existing project keeps its structure. For a new app the agent asks you
  whether you want one shared module or several, and waits. For several it follows one layout:
  `app/` (shared app code and a thin entry point per platform), `core/` (model, data, domain,
  network, database, designsystem, ui, testing), `feature/<name>/api` and `feature/<name>/impl`,
  and convention plugins in `build-logic/`, with fixed rules for which module may depend on which.
- *Source sets.* `commonMain` first, interfaces over `expect`/`actual` classes, no hand-wired
  hierarchy, no library that lacks one of the module's targets.
- *Kotlin.* Read-only by default, no `!!`, sealed types with an exhaustive `when`, `internal`
  unless another module needs it, an injected `Clock`, and no lint or warning silenced to get a
  green build.
- *Platform code.* No leaked `Activity`, permissions where they are used, no app logic repeated
  in Swift, no SDK level or application id changed unasked.
- *Gradle.* Versions in the catalog only, no version change to silence an error, convention
  plugins, the narrowest task that proves the change.
- *Architecture, coroutines, tests.* One direction of data with a `StateFlow<UiState>`, injected
  dispatchers, no swallowed cancellation, hand-written fakes in `commonTest`.
- *Done means* the module compiles for every target it declares, iOS included, and the agent
  says which commands it ran.

**Compose rules.** Every check of [Compose Rules](https://github.com/mrmans0n/compose-rules)
(v0.6.8, Apache-2.0), restated as instructions and listed by the ktlint id and detekt name the
linters report: state, parameters, emitting content, effects, annotations, naming, previews,
modifiers, component defaults, and the four opt-in rules. A project's own lint configuration wins.

**The project's own checks.** When the build names ktlint, Spotless, kotlinter, detekt, the Android
Gradle plugin, the Compose Rules linter, a public API check (the binary compatibility validator or
Kotlin's own `abiValidation`), Kover, a screenshot test tool (Roborazzi, Paparazzi, Compose Preview
Screenshot Testing), a dependency check (Dependency Guard, sort-dependencies, Licensee, Dependency
Analysis), the Compose Stability Analyzer, SQLDelight, Room, kotlinx.serialization, Koin, Kotlin's
explicit API mode or `allWarningsAsErrors`, the rules end with the commands that run them
(`./gradlew detekt`, `./gradlew ktlintCheck`, `./gradlew apiCheck`, `./gradlew koverVerify`, ...)
and the ones that fix formatting (`ktlintFormat`, `spotlessApply`, `formatKotlin`). Reference
screenshots are recorded again only when the task was to change how a screen looks, and the
dependency baseline only when it was to change dependencies; a license the build does not allow is
reported, not allowed. For Room the agent is told that a changed entity needs a higher database
version, a migration and the exported schema file. The agent is told to run those its module applies
and to fix what they report, and to use the task the project's CI runs where that has another name
(`detektAll`). It is also told that a task named for the `Debug` variant has the flavor in its name
in a build with product flavors, and that a module on `com.android.kotlin.multiplatform.library` has
a `lint` task only when it also applies `com.android.lint`. kmpcli does not run them itself. What
has no task to run (Room, DataStore, Paging, Hilt, SQLDelight's foreign keys, kotlinx.serialization,
Koin, Ktor, Coil, Voyager, what a Navigation Compose route may hold, test ads for AdMob, asking
for consent before an ad with the User Messaging Platform, the size of material-icons-extended
and that it gets no more updates, where the call and the theme of core-splashscreen go,
that generating a Baseline Profile needs a device,
the notification permission of Android 13 for Firebase Messaging and KMPNotifier,
LeakCanary in debug builds only, completing and testing a Play in-app update,
the biometric prompt options that fail only when the app runs,
releasing a Media3 player and what its background service declares,
running the release variant where R8 minifies it,
acknowledging a Play Billing purchase,
the iOS framework that RevenueCat's purchases-kmp needs before 3.0.0, the compatibility version
of kotlinx-datetime, the two compiler settings, and in
a Kotlin Multiplatform build that KSP wants its processor added for each target, Navigation 3
wants every key registered, a Compose desktop app needs kotlinx-coroutines-swing for
`Dispatchers.Main` and, with a web target, kotlinx-datetime has one time zone there) comes
under its own heading, as what the build means for a change.

**What CI runs.** When the repository has CI configuration (`.github/workflows`, CircleCI, GitLab
CI, Bitrise), the rules also end with the commands it runs, as written there: Gradle (`./gradlew
:shared:desktopTest :androidApp:assembleDebug`) and the repository's own scripts (`./verify`).
Commands that publish, sign or deploy are left out.

Claude Code gets the rules added to its instructions. An agent driven through ACP (Gemini,
OpenCode) has no place for instructions, so it gets them in front of the first prompt of a
session; a session that is resumed already has them.

## How an agent uses it

Three tasks of one feature, each in its own worktree, all running at once:

```
kmpcli --mode full-access -w -d "Add the settings screen. Run the tests before you finish." </dev/null
kmpcli --mode full-access -w -d "Add the sync repository with unit tests." </dev/null
kmpcli --mode full-access -w -d "Write the migration from schema 3 to 4 and test it." </dev/null
```

Each prints `<id> is running in the background`. Then wait, read and decide:

```
kmpcli ls --all --json        # [{id, title, directory, agent, mode, state, updatedAt}, ...]
kmpcli show 59c7              # the transcript; a turn ends with done, failed or interrupted
kmpcli diff 59c7              # every change the thread made
kmpcli -r 59c7 "the date test fails on a leap year; fix it" </dev/null     # another turn
kmpcli undo 59c7              # or put the files back as they were before the last turn
kmpcli pr 59c7                # commit, push and open a pull request
```

`state` is `running`, `needs_approval`, `open` or `closed`; a background turn is over when it is
no longer `running`.

What an agent has to get right:

- **Pick the mode up front.** Without a person at the terminal every permission request is denied.
  `supervised` is for reading, `auto-edit` may edit files, `full-access` may also run commands.
- **Redirect stdin from `/dev/null`**, or kmpcli reads the prompt from it.
- **Anything that is not a command or an option is a prompt** and starts a turn. Check with
  `kmpcli --help` before guessing a command.
- **Give each thread a way to check itself**: name the test or build command in the prompt, then
  read `diff` before trusting the summary.
- An id may be shortened to any unique prefix. `KMPCLI_NOTIFY=off` keeps background threads from
  sending desktop notifications.

## By hand

```
$ cd my-project
$ kmpcli "add a test for the date parser"
  allow edit src/test/DateParserTest.kt ?
  [y] allow  [a] allow for this session  [n] deny › y
Added `DateParserTest` with three cases.
done · 41.2k in · 310 out
changed 1 file +38 -0

› /diff
› /undo
› /quit
```

A thread is a conversation with an agent, bound to the directory it was started in. kmpcli starts
the agent itself, speaks its protocol, prints the stream as it arrives, asks you before edits and
commands, and keeps every thread on disk so it can be continued later.

A `$` figure on the `done` line appears only when an API key pays for the turn. With a
subscription login nothing is charged per turn, so kmpcli leaves it out.

## Commands

```
kmpcli                        start a thread here and wait for a prompt
kmpcli "fix the failing test" start a thread with a prompt, then stay open
kmpcli -c                     continue the latest thread of this directory
kmpcli -r 59c7 "and the docs" resume a thread by id prefix
kmpcli -d "run the tests"     run the prompt in the background and return at once
kmpcli skill                  print a skill file that teaches another agent to use kmpcli
kmpcli rules                  print the rules for building a KMP app and writing Compose code
                              (inside a project, with its own checks and what its CI runs)
kmpcli ls [--all] [--json]    list threads; running ones are marked; --json is for scripts and agents
kmpcli stop <id> | --all      stop a running turn, or every thread and the background service
kmpcli show [id]              print a transcript
kmpcli rm <id> [--force]      delete a thread and its worktree
kmpcli -w "try the rewrite"   new thread in its own git worktree and branch (kmpcli/<id>)
kmpcli diff [id] [--turn N]   what the thread changed, or what one turn changed
kmpcli undo [id] [--turn N]   put the files back as they were before a turn
kmpcli commit [id] [-m msg]   commit; without -m the message is written for you
kmpcli pr [id]                commit, push, and open a pull request with gh
echo "summarise this repo" | kmpcli     one prompt, then exit (approvals are denied)
```

`--mode supervised | auto-edit | full-access` sets how much the agent may do without asking
(default `supervised`); `--model <name>` picks the model. While a turn runs, Ctrl-C interrupts it.
In a terminal the agent's Markdown is styled as it streams: headings and `**bold**` are bold, inline
code is coloured, fenced code is left as written. Piped output is the agent's text unchanged.

At the prompt: `/help`, `/mode <mode>`, `/model <name>` (from the next turn on), `/diff`, `/undo`,
`/quit`, Ctrl-D. A prompt can have several lines: end a line with `\` to continue on the next, or
paste them all at once. A command takes one line: a paste of several lines that starts with one is
not sent. A line that starts with a path is a prompt, `/tmp is full` included.

## Agents

Claude Code is the default. `--agent` picks another one for a new thread; the thread keeps it.

```
kmpcli --agent gemini "..."                 Gemini CLI (`gemini --acp`)
kmpcli --agent opencode "..."               OpenCode (`opencode acp`)
kmpcli --agent "acp:goose acp" "..."        any other agent that speaks ACP, by its command line
```

Everything but Claude Code is driven through the [Agent Client
Protocol](https://agentclientprotocol.com). An ACP agent asks before it acts and kmpcli answers, so
the permission modes work the same for every agent, and `/mode` takes effect at once. A thread is
resumed in a new process only if the agent can reload sessions; otherwise kmpcli says so and starts
a new conversation. `--model` works for Claude Code and Gemini CLI.

## Background service

The first command starts a service (`kmpcli internal-service`) that owns every agent process and
every thread log; it exits by itself a few seconds after nothing is open or running. A terminal
only attaches to a thread: it sends what you type and prints what the thread does.

- Ctrl-\ or closing the terminal leaves a running turn running. `kmpcli -r <id>` attaches again and
  shows the turn from its prompt on; with piped input it waits for the turn and exits with its
  result.
- `kmpcli -d` starts a turn without attaching, so one terminal can start several threads.
- A thread that finishes, fails or needs an approval while no terminal shows it tells you with a
  macOS notification. `KMPCLI_NOTIFY=off` turns that off; `KMPCLI_NOTIFY=<program>` runs the program
  instead, with the thread's id, `finished`, `failed` or `needs_approval`, and the thread's title.
- `kmpcli ls` marks threads as `[running]`, `[needs approval]` or `[open]`. A turn that needs an
  approval waits until a terminal attaches and answers; with two terminals on one thread, the
  first answer counts.
- An agent is started with the environment of the terminal that attached last, not the service's,
  so `PATH`, API keys and per-directory settings are the ones you see in that shell.
- An agent process is kept only while its thread is open in a terminal or running a turn.
- A turn started without a person (piped input) belongs to that kmpcli process: if the process is
  killed, the turn is stopped. `-d` is the way to start one that stays.
- `kmpcli stop <id>` asks the agent to stop and ends its process only if the turn is still running
  two seconds later, so a thread that stops when asked keeps its process. A second Ctrl-C does not
  wait.
- A second small process (`kmpcli internal-guard`) stops the agents if the service is killed or
  crashes.
- The socket is made for your user only, and the service turns away a connection from any other
  user. The environment a terminal sends stays in the service's memory and is never written to disk.
- The working tree is checkpointed by a separate short-lived process, so git being slow in one
  large repository does not hold up the other threads. A turn's `done` line appears when the agent
  finishes; `changed N files` follows when the checkpoint is ready.
- A newer kmpcli replaces an older service if that service has no thread open, and otherwise says
  so.

In a git repository every turn is checkpointed: the whole working tree, untracked files included,
is committed through a private index to a hidden ref (`refs/kmpcli/<thread>/…`). Your index, HEAD
and branch never move. `diff` and `undo` read those checkpoints, and an undo is itself
checkpointed, so it can be taken back. Undo restores files only; the agent still remembers the turn.

## Environment

| Variable | What it does |
| --- | --- |
| `KMPCLI_HOME` | where threads and the service's socket live (default `~/.kmpcli`) |
| `KMPCLI_NOTIFY` | `off` for no notifications, or a program to run instead of the macOS one |
| `KMPCLI_AGENT` | a program to run in place of `claude`; the tests use it for a scripted agent |
| `KMPCLI_RULES` | `off` starts threads without the KMP and Compose rules; `on` starts them with both, also outside such a project |
| `NO_COLOR` | plain output, no styling |

## Build

```
scripts/check.sh                            # everything below plus ktlint (.editorconfig); run before a commit
./gradlew macosArm64Test                    # unit tests; compiler warnings fail the build
scripts/e2e-git.sh <binary>                 # git features, end to end, with a scripted agent
scripts/e2e-acp.sh <binary>                 # ACP agents, end to end, with a scripted one
scripts/e2e-service.sh <binary>             # background turns, attaching, stopping, several threads
scripts/e2e-prompt.sh <binary>              # the interactive prompt, typed on a pseudo-terminal (needs python3)
./gradlew linkReleaseExecutableMacosArm64   # build/bin/macosArm64/releaseExecutable/kmpcli.kexe
./gradlew install                           # copies it to ~/.local/bin/kmpcli
```

## Layout

- `src/commonMain` — pure Kotlin, no I/O: the event model, one conversation state machine per
  protocol (Claude Code's stream-json, and ACP), the agent table, the terminal renderer, argument
  parsing, and the messages a terminal and the service exchange (`service/Protocol.kt`).
- `src/nativeMain` — POSIX: the service's loop (`Service.kt`), one thread inside it
  (`ThreadRun.kt`), the terminal's side (`Client.kt`), the agent child process, sockets, files and
  signals.
- `src/nativeInterop/cinterop/spawn.def` — what Kotlin's `platform.posix` omits on macOS:
  `posix_spawn`, the executable's path, Unix socket addresses.

Threads live in `~/.kmpcli` (`KMPCLI_HOME` overrides it): `threads.json` is the index and
`threads/<id>.jsonl` is one thread's append-only event log. The service listens on `service.sock`
there (one JSON object per line), holds `service.lock` while it runs, and writes its errors to
`service.log`.
`KMPCLI_AGENT` replaces the `claude`
program, which the tests use to run a scripted agent; `scripts/fake-acp-agent.py` is the scripted
ACP agent.

## Status

Verified against Claude Code 2.1.334 on macOS arm64: streaming, approve and deny, interrupt,
several turns in one process, `/mode`, resuming after a restart, and turn checkpoints.
The git features are verified end to end with a scripted agent (`scripts/e2e-git.sh`), except the
last step of `kmpcli pr`: the push is checked against a local remote, `gh pr create` has not been
run against a real host.

The background service is verified with scripted agents (`scripts/e2e-service.sh`): background
turns, attaching to a running turn, two threads at once, stop, a pending approval, a killed
script's turn being stopped, the service exiting by itself, and after `kill -9` of the service its
agents being stopped and a new service taking over. Leaving with Ctrl-\, attaching again,
Ctrl-C once and twice, answering an approval, and an approval answered from a second terminal
were checked by hand in a terminal, and a background edit with attach was run against Claude Code.
Not verified: a service left over from a real older release (only a stand-in was used), and many
threads at once beyond two.

ACP is verified with a scripted agent (`scripts/e2e-acp.sh`) and against a real one, Claude through
`npx @agentclientprotocol/claude-agent-acp` 0.114.0: approve, the three modes, interrupt, resume in
a new process, checkpoints. Gemini CLI 0.47.0 was only taken as far as its login error, which
kmpcli reports as the failed turn; OpenCode has not been run. Version 0.23.1 of the Claude adapter
answers the first prompt after an interrupt with an empty turn; that is the adapter, and 0.114.0
does not.

## Roadmap

| Feature | State |
| --- | --- |
| KMP and Compose rules given to every thread in such a project, whatever the agent | done |
| Project checks (`compile every target`) run by kmpcli itself | next |
| Threads, streaming, approvals, permission modes, interrupt, resume | done |
| Worktree per thread, turn diffs, checkpoint rollback, commit, push, pull request | done (GitHub through `gh`) |
| OpenCode, Gemini and any other ACP agent | done (through ACP) |
| Codex and Cursor natively | next (both have ACP adapters that work today with `acp:`) |
| Model switch inside a thread | done (`/model`, from the next turn on) |
| Auto permission mode, agent hand-off | next |
| Markdown rendering, multi-line prompts | done (headings, bold and code; lists and links are left as text) |
| Attachments | next |
| Background service, several threads at once, turns that outlive the terminal | done |
| Notifications when a thread finishes or needs you | done |
| PR watching, activity log | next |
| Other source-control hosts, issues, Linear, Jira | later |
| Remote access, MCP server for outside agents | later: the service listens on a local socket only |

## License

Apache-2.0; see [LICENSE](LICENSE).
