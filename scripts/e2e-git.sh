#!/bin/sh
# End-to-end check of the git features against a scripted agent. Usage: scripts/e2e-git.sh <kmpcli binary>
set -u
bin=$(cd "$(dirname "$1")" && pwd)/$(basename "$1")
here=$(cd "$(dirname "$0")" && pwd)
tmp=$(mktemp -d); tmp=$(cd "$tmp" && pwd -P)
export KMPCLI_HOME="$tmp/home" KMPCLI_AGENT="$here/fake-edit-agent.sh" NO_COLOR=1 KMPCLI_NOTIFY=off GIT_PAGER=cat
fails=0
check() { if eval "$2"; then echo "ok    $1"; else echo "FAIL  $1"; fails=$((fails + 1)); fi; }

repo="$tmp/repo"; mkdir -p "$repo/sub"; cd "$repo"
git init -q -b main; git config user.email t@example.com; git config user.name Tester
echo one > a.txt; echo keep > sub/k.txt; git add -A; git commit -qm first
echo mine > untracked.txt; echo staged > s.txt; git add s.txt
head_before=$(git rev-parse HEAD); status_before=$(git status --porcelain)

out=$("$bin" "echo two > a.txt; echo new > new.txt; echo theirs > untracked.txt" </dev/null)
check "turn reports the three changed files" 'echo "$out" | grep -q "changed 3 files +3 -2"'
check "HEAD did not move" '[ "$(git rev-parse HEAD)" = "$head_before" ]'
check "the user index is untouched" '[ "$(git diff --cached --name-only)" = "s.txt" ]'
out=$("$bin" -c "true" </dev/null)
check "a turn that changes nothing reports nothing" '! echo "$out" | grep -q changed'
check "and leaves no checkpoint behind" '[ "$(git for-each-ref refs/kmpcli | wc -l | tr -d " ")" = "2" ]'
"$bin" -c "rm a.txt; echo more >> new.txt" </dev/null >/dev/null

check "diff --turn 1 shows only that turn" '"$bin" diff --turn 1 | grep -q "^+two" && ! "$bin" diff --turn 1 | grep -q "^+more"'
check "diff --turn 3 shows the deletion" '"$bin" diff --turn 3 | grep -q "^deleted file"'
check "diff shows the whole thread" '"$bin" diff | grep -q "^+more"'
check "git chatter on stderr does not confuse it" 'GIT_TRACE=1 "$bin" diff 2>/dev/null | grep -q "^+more"'
check "diff of a turn without changes fails clearly" '"$bin" diff --turn 2 2>&1 | grep -q "turn 2 changed no files"'

"$bin" undo >/dev/null
check "undo brings back the deleted file as turn 1 left it" '[ "$(cat a.txt)" = "two" ] && [ "$(cat new.txt)" = "new" ]'
"$bin" undo --turn 1 >/dev/null
check "undo --turn 1 restores tracked and untracked files" '[ "$(cat a.txt)" = "one" ] && [ "$(cat untracked.txt)" = "mine" ]'
"$bin" -c "mkdir -p deep/er; echo x > deep/er/f.txt; echo y > sub/extra.txt" </dev/null >/dev/null
"$bin" undo >/dev/null
check "undo removes the directories a turn made" '[ ! -e deep ]'
check "and keeps a directory that still has files" '[ -f sub/k.txt ] && [ ! -e sub/extra.txt ]'
check "and removes the file the agent created" '[ ! -e new.txt ]'
check "and keeps files the thread never touched" '[ "$(cat sub/k.txt)" = "keep" ] && [ "$(cat s.txt)" = "staged" ]'
check "and still leaves HEAD and the index alone" '[ "$(git rev-parse HEAD)" = "$head_before" ] && [ "$(git status --porcelain)" = "$status_before" ]'
check "show replays the change lines" '"$bin" show | grep -q "changed 3 files"'

cd "$repo/sub"
out=$("$bin" -w "echo wt > made.txt; pwd > where.txt" </dev/null)
id=$("$bin" ls | head -1 | cut -c1-8); wt="$KMPCLI_HOME/worktrees/$id"
check "worktree thread works in the matching subdirectory" '[ -f "$wt/sub/made.txt" ] && [ "$(cat "$wt/sub/where.txt")" = "$wt/sub" ]'
check "the repository itself is untouched by it" '[ ! -e "$repo/sub/made.txt" ]'
check "it is on its own branch" '[ "$(git -C "$wt" branch --show-current)" = "kmpcli/$id" ]'
check "it is listed under the directory it was started from" '"$bin" ls | grep -q "^$id"'
check "rm refuses while the worktree has changes" '! "$bin" rm "$id" 2>/dev/null && [ -d "$wt" ]'

check "commit writes a message when none is given" '"$bin" commit "$id" >/dev/null && [ "$(git -C "$wt" log -1 --format=%s)" = "Change files as the test asked" ]'
"$bin" -r "$id" "echo again > made.txt" </dev/null >/dev/null
check "commit -m uses the given message" '"$bin" commit "$id" -m "Second change" >/dev/null && [ "$(git -C "$wt" log -1 --format=%s)" = "Second change" ]'
check "commit with nothing to commit fails clearly" '"$bin" commit "$id" 2>&1 | grep -q "nothing to commit"'
git init -q --bare "$tmp/remote.git"; git -C "$repo" remote add origin "$tmp/remote.git"
"$bin" pr "$id" >/dev/null 2>&1
check "pr pushes the branch (gh itself is not run against a real host here)" 'git -C "$tmp/remote.git" rev-parse -q --verify "kmpcli/$id" >/dev/null'
check "rm removes a clean worktree and its checkpoints" '"$bin" rm "$id" >/dev/null && [ ! -d "$wt" ] && [ -z "$(git for-each-ref "refs/kmpcli/$id")" ]'

cd "$tmp"; mkdir plain; cd plain
out=$("$bin" "echo x > f.txt" </dev/null)
check "outside git a turn still runs, without checkpoints" '[ -f f.txt ] && ! echo "$out" | grep -q changed'
check "and diff says why it cannot" '"$bin" diff 2>&1 | grep -q "not in a git repository"'
check "and --worktree says why it cannot" '"$bin" -w hi </dev/null 2>&1 | grep -q "needs a git repository"'

mkdir "$tmp/fresh"; cd "$tmp/fresh"; git init -q -b main
"$bin" "echo x > first.txt" </dev/null >/dev/null
check "undo works in a repository that has no commit and had no files" '"$bin" undo >/dev/null && [ ! -e first.txt ]'

"$bin" stop --all >/dev/null 2>&1
rm -rf "$tmp"
[ "$fails" = 0 ] && echo "all passed" || { echo "$fails failed"; exit 1; }
