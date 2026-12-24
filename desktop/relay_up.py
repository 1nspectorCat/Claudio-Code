#!/usr/bin/env python3
"""Keeps the relay on THIS computer running (installs made without a server).

Called by the SessionStart hook, by the voice hook and by the listener: whoever needs
the relay first starts it. That is why no service, no autostart entry and no admin
rights are needed: the relay matters only while Claude Code is in use.
With a relay on a remote server this does nothing.
"""
import json, os, socket, subprocess, sys, time

VOICE = os.path.dirname(os.path.abspath(__file__))
RELAY = os.path.join(VOICE, "relay")

def load(path):
    with open(path, encoding="utf-8-sig") as f:
        return json.load(f)

def alive(port):
    try:
        socket.create_connection(("127.0.0.1", port), timeout=1.5).close()
        return True
    except OSError:
        return False

def spawn(cmd, cwd):
    kw = dict(cwd=cwd, stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL,
              stderr=open(os.path.join(cwd, "relay.err"), "ab"))
    if os.name != "nt":
        return subprocess.Popen(cmd, start_new_session=True, **kw)
    flags = subprocess.CREATE_NO_WINDOW | subprocess.CREATE_NEW_PROCESS_GROUP
    try:    # leave the caller's job object, or the relay dies together with the terminal
        return subprocess.Popen(cmd, creationflags=flags | subprocess.CREATE_BREAKAWAY_FROM_JOB, **kw)
    except OSError:
        return subprocess.Popen(cmd, creationflags=flags, **kw)

def ensure():
    """True when the relay is reachable, or is not ours to start."""
    cfg = load(os.path.join(VOICE, "bridge", "config.json"))
    if not cfg.get("local"):
        return True
    port = load(os.path.join(RELAY, "config.json"))["port"]
    if alive(port):
        return True
    if os.path.exists(os.path.join(RELAY, "stopped")):      # install.py updates or removes it
        return False
    p = spawn([cfg["node"], os.path.join(RELAY, "relay.js")], RELAY)
    for _ in range(40):
        time.sleep(0.25)
        if alive(port):
            time.sleep(1)                   # another session may have won the port: ours exits then
            if p.poll() is None:            # the pid is needed only to stop it on update
                with open(os.path.join(RELAY, "relay.pid"), "w") as f:
                    f.write(str(p.pid))
            return True
    return False

if __name__ == "__main__":
    try:
        ensure()
    except Exception as e:      # a hook must never disturb the session
        print("relay_up: %s" % e, file=sys.stderr)
