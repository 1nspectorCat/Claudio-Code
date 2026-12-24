#!/usr/bin/env python3
"""Waits for the next spoken message of ONE Claude Code session, then exits.

  python listen.py <session-id>

Prints `VOICE_MSG <path>` (UTF-8 text file) and exits, so the background task ends and
the session wakes up. The skill reads the file, deletes it and starts this again.

- The relay hands a queue over once, so the text goes to a file first; a file nobody read
  is printed again by the next run.
- A newer listener of the same session replaces the older one (nonce file): two of them
  would split the messages.
- It exits by itself after a day, so a listener whose session died does not live forever.
"""
import glob, json, os, re, ssl, sys, time, urllib.parse, urllib.request

VOICE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, VOICE)
import relay_up

LIFETIME = 24 * 3600

def note(sid, what):
    with open(os.path.join(VOICE, "bridge_life.log"), "a", encoding="utf-8") as f:
        f.write("%s %s %s\n" % (time.strftime("%Y-%m-%dT%H:%M:%S"), sid, what))

def main():
    if len(sys.argv) != 2 or not re.fullmatch(r"[A-Za-z0-9_-]{8,80}", sys.argv[1]):
        sys.exit("usage: listen.py <session-id>")
    sid = sys.argv[1]
    sys.stdout.reconfigure(encoding="utf-8")        # the path may hold a non-Latin user name
    inbox = os.path.join(VOICE, "inbox")
    os.makedirs(inbox, exist_ok=True)

    nonce_file = os.path.join(inbox, "nonce_%s" % sid)
    nonce = "%d-%d" % (os.getpid(), time.time_ns())
    with open(nonce_file, "w") as f:
        f.write(nonce)

    left = sorted(glob.glob(os.path.join(inbox, "msg_%s_*.txt" % sid)))
    if left:
        for p in left:
            print("VOICE_MSG " + p.replace("\\", "/"), flush=True)
        return

    cfg = relay_up.load(os.path.join(VOICE, "bridge", "config.json"))
    tls = ssl.create_default_context(cafile=os.path.join(VOICE, "bridge", cfg["cacert"]))
    url = "%s/consume?token=%s&session=%s" % (
        cfg["url"], urllib.parse.quote(cfg["token"]), urllib.parse.quote(sid))
    note(sid, "ARMED")
    t0, failing = time.time(), False
    while time.time() - t0 < LIFETIME:
        with open(nonce_file) as f:
            if f.read() != nonce:
                note(sid, "replaced by a newer listener")
                print("REPLACED by a newer listener")
                return
        try:
            with urllib.request.urlopen(url, timeout=10, context=tls) as r:
                text = r.read().decode("utf-8")
            if failing:
                note(sid, "relay is back")
                failing = False
        except Exception as e:
            if not failing:
                note(sid, "relay unreachable: %s" % e)
                failing = True
            try:
                relay_up.ensure()
            except Exception:
                pass
            time.sleep(5)
            continue
        if text.strip():
            path = os.path.join(inbox, "msg_%s_%d.txt" % (sid, time.time_ns()))
            with open(path, "w", encoding="utf-8") as f:
                f.write(text + "\n")
            note(sid, "message")
            print("VOICE_MSG " + path.replace("\\", "/"), flush=True)
            return
        time.sleep(3)
    note(sid, "expired")
    print("EXPIRED after a day without messages")

if __name__ == "__main__":
    main()
