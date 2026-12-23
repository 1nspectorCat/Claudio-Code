# Claudio Code — setting up your own relay (SETUP)

The detailed companion of the [Quick start](../README.md#quick-start). Follow the Quick start for
the commands; this page explains what they do and what to check when something fails.

There is no shared server: every user runs THEIR OWN bridge. Three parts:

```
Claude Code (your computer)                 your server (any VPS)        phone
Stop hook voices the reply   ── HTTPS ──▶  relay.js (Node, port 8443) ◀── Claudio Code (APK)
and posts the OGG to the relay             session queues, /utt, WSS      plays replies, sends voice
```

## 1. Server

Needed: a Linux server with a public IP, Node.js 18+, `openssl`, `curl`. `pm2` keeps the relay
running; `qrencode` draws the QR code.

`install-relay.sh` (run it in a folder that also holds `relay.js`; the Quick start uses
`~/voice_bridge`):

- installs the only npm dependency, `ws`, if it is missing;
- detects the public IPv4 (override: `IP=x.x.x.x`);
- creates a self-signed certificate (`cert.pem`, `key.pem`) that names this IP, and a token in
  `config.json`;
- starts the relay (with pm2 if installed, otherwise with `nohup`) and checks that it answers;
- prints the phone setup link and QR code, and the config line for the computer.

Running it again keeps the existing token and port. To use another port, set it on the first run
(`PORT=9000 bash install-relay.sh`) or edit `config.json` and rerun. Open that TCP port in the
provider's firewall.

If the server's IP changes, delete `cert.pem` and `key.pem`, rerun the script, scan the new QR
code, update `url` on the computer and copy the new `cert.pem`.

## 2. Computer with Claude Code

Prerequisites: Python 3 with `edge-tts` (installed for the same interpreter the hook runs),
`ffmpeg` and `curl` on PATH. On Windows use Git Bash; `python --version` must print a version
(if it opens the Microsoft Store, Python is not on PATH).

Files:

| Path | What it is |
|---|---|
| `~/.claude/voice/readback.py` | the Stop hook, from `desktop/` |
| `~/.claude/voice/bridge/config.json` | relay address and token |
| `~/.claude/voice/bridge/cert.pem` | copy of the server's `cert.pem` |
| `~/.claude/voice/ON` | empty file: voice is on. Delete it to switch the voice off |
| `~/.claude/skills/voice-bridge/` | the skill, from `desktop/skill/voice-bridge` |
| `~/.claude/voice/readback.log` | the hook's log |

`config.json` (see `desktop/bridge-config.example.json`):

```json
{ "url": "https://YOUR.SERVER.IP:8443", "token": "YOUR_TOKEN", "cacert": "cert.pem", "voice": "en-US-JennyNeural" }
```

- `cacert` is a file name inside `~/.claude/voice/bridge/`. Without it `curl` rejects the
  self-signed certificate and nothing reaches the phone.
- `voice` is optional. Any edge-tts voice works (`edge-tts --list-voices`).

Stop hook in `~/.claude/settings.json` (`python3` on macOS and Linux). `"async": true` keeps the
session from waiting while the reply is being voiced:

```json
{
  "hooks": {
    "Stop": [
      { "hooks": [ { "type": "command", "command": "python ~/.claude/voice/readback.py", "async": true } ] }
    ]
  }
}
```

The hook only sends replies to the phone. To hear you, a session needs the inbox poller: type
`/voice-bridge` in each session you want to talk to.

## 3. Phone

1. Install the APK.
2. Scan the QR code from your server with the camera (or open the `claudio://setup?...` link) and
   confirm the server — address, token and certificate fingerprint are set automatically.
   Fallback: "paste from clipboard" on the first screen, or settings → "advanced" → "paste config
   from clipboard", with the one line `address|token|pin` (or JSON).
3. Tap the circle, say "hello", tap the circle again to send.

## If something fails

- **No reply audio on the phone.** Check that `~/.claude/voice/ON` exists, restart Claude Code after
  editing `settings.json`, then read `readback.log`. `rc=60` means a certificate problem
  (`cacert`), `rc=7` or `rc=28` means the address is wrong or the port is closed.
- **Is the relay reachable?** On the computer:
  `curl --cacert ~/.claude/voice/bridge/cert.pem "https://YOUR.SERVER.IP:8443/status?token=YOUR_TOKEN"`.
- **Relay problems.** On the server: `pm2 logs voice-relay` (or `relay.out` without pm2).
- **The phone says the channel is not listening.** Run `/voice-bridge` in that session again.

## Whisper (optional, advanced)

By default recognition uses Android's own recognizer. If you want server-side recognition
(better in noise), install whisper.cpp and `transcribe.js` from the repository on your server,
then turn on the Whisper switch in the app's "advanced" section.

`transcribe.js` expects the relay in `~/voice_bridge` and whisper.cpp built in `~/whisper.cpp`
with the `base` model (`models/ggml-base.bin`).

Recognition language is set by the `WHISPER_LANG` environment variable of `transcribe.js`
(passed to whisper.cpp as `-l`):

- `auto` (default) — whisper detects the language of each recording;
- `en`, `de`, … — pin one language: more reliable on short phrases and in noise;
- `ru` — Russian; English voice commands ("send", "cancel") are then switched off on the server.

With pm2: `WHISPER_LANG=en pm2 start transcribe.js --name voice-whisper --update-env`
(or `env: { WHISPER_LANG: "en" }` in an ecosystem file). Server-side voice commands follow the
same strict rule as the app: "send" / "send it" / "send please" / "send now" or "cancel" only
as the last sentence of their own.

Notes on `transcribe.js`:

- On start it tries `sudo -n renice -5` on itself so recognition keeps up when the server is
  busy. Without passwordless sudo nothing happens and whisper simply runs at a lower priority.
- `KEEP_EMPTY=1` keeps the audio of the last 40 segments where nothing was recognized in
  `empty_keep/` next to the script, for debugging. Off by default: no audio is stored.

## Appendix: manual server setup

Only if `install-relay.sh` does not fit. The relay reads its settings from `config.json` next to it.
In the folder with `relay.js`, replace `YOUR.SERVER.IP`:

```bash
npm install ws
openssl req -x509 -newkey rsa:2048 -nodes -keyout key.pem -out cert.pem -days 3650 \
  -subj "/CN=claudio-relay" -addext "subjectAltName=IP:YOUR.SERVER.IP"
TOKEN=$(head -c 24 /dev/urandom | base64 | tr -d '+/=')
printf '{ "token": "%s", "port": 8443, "tlsKey": "key.pem", "tlsCert": "cert.pem", "keepAudio": 100 }\n' "$TOKEN" > config.json
openssl x509 -in cert.pem -outform DER | sha256sum | awk '{print $1}'   # this is the PIN
node relay.js                                                           # or: pm2 start relay.js --name voice-relay
```

The phone takes `https://YOUR.SERVER.IP:8443|TOKEN|PIN`; the computer takes the `config.json`
shown in section 2. Port 8443 is only an example.
