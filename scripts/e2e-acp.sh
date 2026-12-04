#!/bin/sh
# End-to-end check of ACP agents against a scripted one. Usage: scripts/e2e-acp.sh <kmpcli binary>
set -u
bin=$(cd "$(dirname "$1")" && pwd)/$(basename "$1")
here=$(cd "$(dirname "$0")" && pwd)
tmp=$(mktemp -d); tmp=$(cd "$tmp" && pwd -P)
export KMPCLI_HOME="$tmp/home" FAKE_ACP_SESSIONS="$tmp/sessions" NO_COLOR=1 KMPCLI_NOTIFY=off
agent="acp:$here/fake-acp-agent.py"
fails=0
check() { if eval "$2"; then echo "ok    $1"; else echo "FAIL  $1"; fails=$((fails + 1)); fi; }

repo="$tmp/repo"; mkdir -p "$repo"; cd "$repo"
git init -q -b main; git config user.email t@example.com; git config user.name Tester
echo one > a.txt; git add -A; git commit -qm first

out=$("$bin" --agent "$agent" "denied.txt" </dev/null)
check "supervised with nobody to ask denies the write" '[ ! -e denied.txt ] && echo "$out" | grep -q "did not write denied.txt"'
check "and shows the request and the denial" 'echo "$out" | grep -q "allow edit Write denied.txt" && echo "$out" | grep -q "denied"'
check "and reports the failed tool" 'echo "$out" | grep -q "failed Write denied.txt"'

out=$("$bin" -c --mode auto-edit "b.txt" </dev/null)
check "auto-edit allows the write without asking" '[ "$(cat b.txt)" = "made by fake-1" ] && ! echo "$out" | grep -q "allow edit"'
check "the continued thread reloaded its session without replaying it" '! echo "$out" | grep -q "replayed history"'
check "the streamed pieces print as one message" 'echo "$out" | grep -q "^wrote b.txt$"'
check "the turn reports usage and the changed file" 'echo "$out" | grep -q "done · 2 in · 3 out" && echo "$out" | grep -q "changed 1 file +1 -0"'
check "show replays the whole message once" '[ "$("$bin" show | grep -c "^wrote b.txt$")" = "1" ]'
check "undo works for an ACP thread" '"$bin" undo >/dev/null && [ ! -e b.txt ]'

: > "$FAKE_ACP_SESSIONS"
out=$("$bin" -c --mode full-access "c.txt" </dev/null)
check "a session the agent forgot becomes a new one, with a notice" 'echo "$out" | grep -q "could not be reloaded (no such session)" && [ -e c.txt ]'

check "an unknown agent is refused before anything is created" '"$bin" --agent cursor -w hi </dev/null 2>&1 | grep -q "unknown agent cursor" && [ ! -d "$KMPCLI_HOME/worktrees" ]'
check "an agent that is not installed fails clearly" '"$bin" --agent "acp:no-such-agent-binary" hi </dev/null 2>&1 | grep -qi "no-such-agent-binary"'
check "--model is refused for an agent that takes none" '"$bin" --agent "$agent" --model x hi </dev/null 2>&1 | grep -q "not supported"'
check "--agent cannot change an existing thread" '"$bin" -c --agent gemini hi </dev/null 2>&1 | grep -q "for a new thread"'
check "no agent is left running" '! ps -axo command | grep -v grep | grep -q "fake-acp-agent.py"'

"$bin" stop --all >/dev/null 2>&1
rm -rf "$tmp"
[ "$fails" = 0 ] && echo "all passed" || { echo "$fails failed"; exit 1; }
