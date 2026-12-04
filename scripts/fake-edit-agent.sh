#!/bin/sh
# A scripted stand-in for Claude Code. Each prompt is a shell command, which it runs in its
# working directory, so tests can make "the agent" edit files. Called with -p and no
# stream-json it is the one-shot text generator and prints a fixed commit message.
case "$*" in
  *stream-json*) ;;
  *) echo "Change files as the test asked"; exit 0 ;;
esac
echo '{"type":"system","subtype":"init","session_id":"fake-session"}'
while read -r line; do
  command=$(printf '%s' "$line" | sed -e 's/.*"text":"//' -e 's/"}\]}}$//')
  sh -c "$command" >/dev/null 2>&1
  echo '{"type":"assistant","message":{"id":"m","content":[{"type":"text","text":"ran it"}]}}'
  echo '{"type":"result","subtype":"success","is_error":false}'
done
