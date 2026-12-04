#!/usr/bin/env python3
"""Runs a program on a pseudo-terminal, as a person at a keyboard would.

Usage: pty-session.py <program> [<wait-for> <send>]...
Each <send> is typed once <wait-for> has appeared after the previous one; \\n in it is Enter.
Prints everything the program showed, without colours, and exits with the program's status.
"""
import os
import pty
import re
import select
import sys
import time

DEADLINE_SECONDS = 30
# A person does not type the instant a prompt appears, and kmpcli may still be printing.
PAUSE_SECONDS = 0.3

program, steps = sys.argv[1], sys.argv[2:]
pid, fd = pty.fork()
if pid == 0:
    os.execv(program, [program])

started = time.time()
unmatched = ""
step = 0
due = None
while time.time() - started < DEADLINE_SECONDS:
    if select.select([fd], [], [], 0.05)[0]:
        try:
            data = os.read(fd, 4096)
        except OSError:
            break
        if not data:
            break
        text = re.sub(r"\x1b\[[0-9;]*m", "", data.decode(errors="replace"))
        sys.stdout.write(text)
        unmatched += text
    if step < len(steps) and steps[step] in unmatched:
        due = due or time.time() + PAUSE_SECONDS
        if time.time() >= due:
            unmatched = unmatched.split(steps[step], 1)[1]
            os.write(fd, steps[step + 1].replace("\\n", "\n").encode())
            step += 2
            due = None
else:
    os.kill(pid, 15)
sys.stdout.flush()
sys.exit(os.waitpid(pid, 0)[1] >> 8)
