package dev.androidpoet.kmpcli.cli

/**
 * What `kmpcli skill` prints: instructions for another coding agent on handing work to kmpcli.
 * Kept next to the argument parser, because every line of it describes that parser's commands.
 */
val SKILL = """
---
name: kmpcli
description: Hand a coding task to another agent thread with kmpcli, in the foreground or in the background, then read what it did. Use to run several tasks at once, or to keep a long task going after this session ends.
---

# kmpcli

kmpcli runs coding-agent threads (Claude Code by default) from the command line. A thread works
in the directory it was started in. Threads live in a background service, so they keep running
when the command that started them returns.

## Run a task and wait for it

    kmpcli --mode full-access "<prompt>" </dev/null

Prints the thread's transcript and exits 0 if the turn completed, 1 if it failed or was stopped.
Without a person at the terminal every permission request is denied, so pick the mode the task
needs: `supervised` (read-only work), `auto-edit` (may edit files), `full-access` (may also run
commands).

## Run a task in the background

    kmpcli --mode full-access -d "<prompt>" </dev/null

Returns at once and prints `<id> is running in the background`. Add `-w` to give the thread its
own git worktree and branch, which is what keeps two threads in one repository apart.

## See what threads are doing

    kmpcli ls --all --json

One line of JSON: an array of `{id, title, directory, agent, mode, state, updatedAt}`. `state`
is `running`, `needs_approval` (blocked until a person answers; avoid it by choosing the mode
up front), `open`, or `closed`. A background turn is over when its state is no longer `running`.

## Read the result

    kmpcli show <id>          the whole transcript; the last line of a turn is done, failed or interrupted
    kmpcli diff <id>          every change the thread made to files (git repositories only)

## Continue, stop, undo

    kmpcli -r <id> "<prompt>" </dev/null     another turn in the same conversation
    kmpcli stop <id>                         stop the running turn
    kmpcli undo <id>                         put the files back as they were before the last turn
    kmpcli rm <id>                           delete the thread (and its worktree)

## Kotlin Multiplatform projects

    kmpcli rules              the rules for building a Kotlin Multiplatform app and for Compose code

In a Kotlin Multiplatform or Compose project a thread is given these rules by itself. Read them
once yourself before you write prompts for such a project. Run inside the project, the command
ends with `## This project's checks` (the Gradle tasks for the linters and checks its build
names), what its libraries and compiler settings ask of a change, and `## What CI runs` (the
commands of its CI configuration). Name in each prompt the module and the command from there
that proves the work. For a new app, ask your user whether they want one module or several, and
say which in the prompt: a background thread has nobody to ask. An empty directory is not yet
such a project, so start the first thread of a new app with the rules:

    KMPCLI_RULES=on kmpcli --mode full-access "<prompt>" </dev/null

## Rules

- Always redirect stdin from /dev/null, or kmpcli reads the prompt from it.
- Anything that is not a known command or option is a prompt and starts a turn. Check a command
  with `kmpcli --help` before guessing.
- An id may be shortened to any unique prefix.
- Set `KMPCLI_NOTIFY=off` to keep background threads from sending desktop notifications.
""".trimIndent()
