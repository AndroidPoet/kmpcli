#!/usr/bin/env python3
"""Stands in for an ACP agent in tests. Each prompt is a file name: the agent asks to write
it, writes it if allowed, and says what happened. Sessions it is asked to load are known
only if FAKE_ACP_SESSIONS (a file of ids) lists them. The first line of everything that
comes before the file name in a prompt is added to FAKE_ACP_PREAMBLES, when that is set."""
import json
import os
import sys

sessions_file = os.environ.get("FAKE_ACP_SESSIONS")


def send(message):
    sys.stdout.write(json.dumps({"jsonrpc": "2.0", **message}) + "\n")
    sys.stdout.flush()


def update(session, body):
    send({"method": "session/update", "params": {"sessionId": session, "update": body}})


def say(session, text):
    update(session, {"sessionUpdate": "agent_message_chunk", "content": {"type": "text", "text": text}})


def known_sessions():
    if not sessions_file or not os.path.exists(sessions_file):
        return []
    return open(sessions_file).read().split()


prompt_id = None
session = None
name = None
for line in sys.stdin:
    message = json.loads(line)
    method = message.get("method")
    if method == "initialize":
        send({"id": message["id"], "result": {"protocolVersion": 1, "agentCapabilities": {"loadSession": True}}})
    elif method == "session/new":
        session = "fake-%d" % (len(known_sessions()) + 1)
        if sessions_file:
            open(sessions_file, "a").write(session + "\n")
        send({"id": message["id"], "result": {"sessionId": session}})
    elif method == "session/load":
        session = message["params"]["sessionId"]
        if session in known_sessions():
            say(session, "replayed history")
            send({"id": message["id"], "result": None})
        else:
            send({"id": message["id"], "error": {"code": -32002, "message": "no such session"}})
    elif method == "session/prompt":
        prompt_id = message["id"]
        name = message["params"]["prompt"][-1]["text"]
        if os.environ.get("FAKE_ACP_PREAMBLES"):
            with open(os.environ["FAKE_ACP_PREAMBLES"], "a") as preambles:
                for block in message["params"]["prompt"][:-1]:
                    preambles.write(block["text"].splitlines()[0] + "\n")
        call = {"toolCallId": "t1", "title": "Write " + name, "kind": "edit", "status": "pending", "rawInput": {"content": "made by " + session}}
        update(session, {"sessionUpdate": "tool_call", **call})
        options = [{"kind": "allow_once", "optionId": "yes", "name": "Allow"}, {"kind": "reject_once", "optionId": "no", "name": "Reject"}]
        send({"id": "perm", "method": "session/request_permission", "params": {"sessionId": session, "toolCall": call, "options": options}})
    elif message.get("id") == "perm":
        outcome = message["result"]["outcome"]
        allowed = outcome.get("optionId") == "yes"
        if allowed:
            open(name, "w").write("made by " + session + "\n")
        update(session, {"sessionUpdate": "tool_call_update", "toolCallId": "t1", "status": "completed" if allowed else "failed"})
        say(session, "wrote " if allowed else "did not write ")
        say(session, name)
        stop = "cancelled" if outcome["outcome"] == "cancelled" else "end_turn"
        send({"id": prompt_id, "result": {"stopReason": stop, "usage": {"inputTokens": 2, "outputTokens": 3}}})
