#!/bin/sh
# End-to-end check of the background service against scripted agents.
# Usage: scripts/e2e-service.sh <kmpcli binary>
set -u
bin=$(cd "$(dirname "$1")" && pwd)/$(basename "$1")
here=$(cd "$(dirname "$0")" && pwd)
# Short on purpose: the service's socket lives here, and a socket's path may only be 103 bytes.
tmp=$(mktemp -d /tmp/kmpcli-e2e.XXXXXX); tmp=$(cd "$tmp" && pwd -P)
export KMPCLI_HOME="$tmp/home" KMPCLI_AGENT="$here/fake-edit-agent.sh" NO_COLOR=1 KMPCLI_NOTIFY=off GIT_PAGER=cat
fails=0
check() { if eval "$2"; then echo "ok    $1"; else echo "FAIL  $1"; fails=$((fails + 1)); fi; }
# The process holding this home's service lock: the service, and nothing it started.
service_pid() { lsof -t "$KMPCLI_HOME/service.lock" 2>/dev/null; }
service() { [ -n "$(service_pid)" ]; }
# Waits up to five seconds for a condition.
until_true() { n=0; until eval "$1"; do n=$((n + 1)); [ "$n" -gt 50 ] && return 1; sleep 0.1; done; }

repo="$tmp/repo"; mkdir -p "$repo"; cd "$repo"
git init -q -b main; git config user.email t@example.com; git config user.name Tester
echo one > a.txt; git add -A; git commit -qm first

started=$(date +%s)
out=$("$bin" -d "sleep 2; echo two > a.txt" </dev/null)
id=$("$bin" ls | head -1 | cut -c1-8)
check "-d returns before the turn is over" '[ $(( $(date +%s) - started )) -lt 2 ] && echo "$out" | grep -q "$id is running in the background"'
check "ls marks the thread as running" '"$bin" ls | grep -q "^$id .*\[running\]"'
check "a prompt for a thread that is running is refused" '"$bin" -r "$id" "more" </dev/null 2>&1 | grep -q "is running a turn"'
check "undo is refused while the turn runs" '"$bin" undo "$id" 2>&1 | grep -q "is running a turn"'
check "rm is refused while the turn runs" '! "$bin" rm "$id" 2>/dev/null && "$bin" ls | grep -q "^$id"'
out=$("$bin" -r "$id" </dev/null)
check "attaching shows the turn from its prompt to its end" 'echo "$out" | grep -q "^› sleep 2" && echo "$out" | grep -q "^ran it$" && echo "$out" | grep -q "^done"'
check "and what it changed, after the done line" 'echo "$out" | sed -n "/^done/,\$p" | grep -q "changed 1 file +1 -1"'
check "the turn ran with nobody watching" '[ "$(cat a.txt)" = "two" ]'
check "ls no longer marks it" '! "$bin" ls | grep -q "\["'
check "the log holds the turn once" '[ "$("$bin" show "$id" | grep -c "^ran it$")" = "1" ]'

printf '#!/bin/sh\necho "$@" >> "%s/told"\n' "$tmp" > "$tmp/tell"; chmod +x "$tmp/tell"
KMPCLI_NOTIFY="$tmp/tell" "$bin" -r "$id" -d "true" </dev/null >/dev/null
check "a turn that ends with nobody watching tells the user" 'until_true "grep -q \"^$id finished \" \"$tmp/told\" 2>/dev/null"'
KMPCLI_NOTIFY="$tmp/tell" "$bin" -r "$id" "true" </dev/null >/dev/null
check "a turn that was watched does not" '[ "$(wc -l < "$tmp/told" | tr -d " ")" = "1" ]'
KMPCLI_NOTIFY="$tmp/tell" "$bin" -r "$id" -d 'kill $PPID' </dev/null >/dev/null
check "a turn whose agent dies tells the user that it failed" 'until_true "grep -q \"^$id failed \" \"$tmp/told\""'
check "and the thread takes the next prompt in a new agent" '"$bin" -r "$id" "true" </dev/null | grep -q "^done"'

mkdir "$tmp/one" "$tmp/two"
started=$(date +%s)
(cd "$tmp/one" && "$bin" -d "sleep 2; echo 1 > f" </dev/null >/dev/null)
(cd "$tmp/two" && "$bin" -d "sleep 2; echo 2 > f" </dev/null >/dev/null)
check "two threads run at the same time" '[ "$("$bin" ls --all | grep -c "\[running\]")" = "2" ]'
check "ls --json reports both as running" '[ "$("$bin" ls --all --json | grep -o "\"state\":\"running\"" | wc -l | tr -d " ")" = "2" ]'
check "in one service, whose lock no agent has inherited" '[ "$(service_pid | wc -l | tr -d " ")" = "1" ]'
until_true '! "$bin" ls --all | grep -q "\[running\]"'
check "and both finish in the time of one" '[ -f "$tmp/one/f" ] && [ -f "$tmp/two/f" ] && [ $(( $(date +%s) - started )) -lt 4 ]'

cd "$tmp/one"
"$bin" -c -d 'echo $$ > pid; exec sleep 30' </dev/null >/dev/null
one=$("$bin" ls | head -1 | cut -c1-8)
check "stop ends a running turn, even if the agent does not listen" '"$bin" stop "$one" | grep -q "^stopped $one" && until_true "! \"$bin\" ls | grep -q \"\\[\""'
check "and the turn is recorded as not finished" '"$bin" show "$one" | tail -3 | grep -Eq "interrupted|failed"'
check "and the command the agent was running is gone" 'until_true "! kill -0 $(cat pid) 2>/dev/null"'
check "stop says so when nothing is running in the thread" '"$bin" stop "$one" 2>&1 | grep -q "not running a turn"'
out=$("$bin" -c "echo after > g" </dev/null)
check "the stopped thread takes the next prompt" '[ "$(cat g)" = "after" ] && echo "$out" | grep -q "^done"'

"$bin" -c 'echo $$ > pid; exec sleep 30' </dev/null >/dev/null &
script=$!
until_true '[ -s pid ] && "$bin" ls | grep -q "\[running\]"'
kill -9 "$script"; wait "$script" 2>/dev/null
check "a turn started without a person stops when its kmpcli is killed" 'until_true "! \"$bin\" ls | grep -q \"\\[\"" && until_true "! kill -0 $(cat pid) 2>/dev/null"'
rm -f pid

MARK=first "$bin" -c 'echo $MARK > m1' </dev/null >/dev/null
MARK=second "$bin" -c 'echo $MARK > m2' </dev/null >/dev/null
check "the agent gets the environment of the terminal that prompts" '[ "$(cat m1)" = "first" ] && [ "$(cat m2)" = "second" ]'

cd "$repo"
acp="acp:$here/fake-acp-agent.py"
KMPCLI_NOTIFY="$tmp/tell" FAKE_ACP_SESSIONS="$tmp/sessions" "$bin" --agent "$acp" -d "ask.txt" </dev/null >/dev/null
asked=$("$bin" ls | head -1 | cut -c1-8)
check "a background turn that needs an approval waits for one" 'until_true "\"$bin\" ls | grep -q \"^$asked .*\\[needs approval\\]\""'
check "and tells the user that it does, once" 'until_true "grep -q \"^$asked needs_approval \" \"$tmp/told\"" && sleep 0.5 && [ "$(grep -c "^$asked " "$tmp/told")" = "1" ]'
out=$("$bin" -r "$asked" </dev/null)
check "attaching without a person shows the request and denies it" 'echo "$out" | grep -q "allow edit Write ask.txt" && echo "$out" | grep -q "denied" && [ ! -e ask.txt ]'

check "no agent is left when nothing is open" 'until_true "! pgrep -f fake-edit-agent.sh >/dev/null && ! pgrep -f fake-acp-agent.py >/dev/null"'
check "the service is still there for the next command" 'service'
sleep 4
check "and exits by itself when nothing is open or running" '! service'

"$bin" -r "$id" -d "sleep 30" </dev/null >/dev/null
check "stop --all stops the service" '"$bin" stop --all | grep -q "stopped every thread" && until_true "! service"'
check "and its agents" '! pgrep -f fake-edit-agent.sh >/dev/null'
check "stop --all with nothing running says so" '"$bin" stop --all 2>&1 | grep -q "nothing is running"'

"$bin" -r "$id" -d 'echo $$ > pid; exec sleep 30' </dev/null >/dev/null
until_true '[ -s pid ]'
kill -9 "$(service_pid)"
check "the agents of a service that was killed are stopped" 'until_true "! kill -0 $(cat pid) 2>/dev/null"'
out=$("$bin" -r "$id" "echo back > back.txt" </dev/null 2>&1)
check "a service that was killed is replaced on the next command" '[ "$(cat back.txt)" = "back" ] && echo "$out" | grep -q "^done"'

"$bin" stop --all >/dev/null 2>&1

long="$tmp/$(printf 'h%.0s' $(seq 1 140))"
(cd "$tmp/two" && KMPCLI_HOME="$long" "$bin" "echo far > far.txt" </dev/null >/dev/null; KMPCLI_HOME="$long" "$bin" stop --all >/dev/null 2>&1)
check "a home whose path is too long for a socket address works all the same" '[ "$(cat "$tmp/two/far.txt")" = "far" ]'

rm -rf "$tmp"
[ "$fails" = 0 ] && echo "all passed" || { echo "$fails failed"; exit 1; }
