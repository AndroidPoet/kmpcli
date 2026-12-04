#!/bin/sh
# Stands in for Claude Code in tests: records its arguments, then answers every prompt.
echo "$@" >> "$FAKE_AGENT_ARGS"
echo '{"type":"system","subtype":"init","session_id":"fake-session"}'
while read -r line; do
  echo '{"type":"assistant","message":{"id":"msg_1","content":[{"type":"text","text":"pong"}]}}'
  echo '{"type":"result","subtype":"success","is_error":false,"usage":{"input_tokens":1,"output_tokens":1}}'
done
