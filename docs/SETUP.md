# Claudio Code: setup details (SETUP)

Start with the [Quick start](../README.md#quick-start). This page explains what the installer does,
how to use your own server instead, and what to check when something fails.

## What install.py does

It needs only Python 3.9+ and Claude Code, asks for no admin rights and writes only to `~/.claude` (pip also keeps its usual download cache):

| Path | What it is |
|---|---|
| `~/.claude/voice/venv/` | private Python environment: speech engine, ffmpeg, Node.js if you have none |
| `~/.claude/voice/relay/` | the relay: `relay.js`, its token, certificate and log |
| `~/.claude/voice/bridge/config.json` | address and token for the hook and the skill, and the voice |
| `~/.claude/voice/readback.py` | the hook that voices replies |
| `~/.claude/voice/relay_up.py` | starts the relay when Claude Code starts; there is no system service |
| `~/.claude/voice/ON` | empty file: voice is on. Delete it to switch the voice off |
| `~/.claude/voice/readback.log` | every reply sent and every failure |
| `~/.claude/skills/voice-bridge/` | the `/voice-bridge` skill |

It also adds two hooks (`Stop` and `SessionStart`) to `~/.claude/settings.json`. Your other settings
stay as they are, and a copy of the old file is kept next to it.

Running it again is safe: the token and the certificate stay the same. Run it again after
`git pull` to update, or when the computer's address changed (then scan the new second QR code).

Options:

- `--voice en-GB-SoniaNeural`: another voice, any edge-tts voice works;
- `--lan`: use the Wi-Fi address even if Tailscale is running;
- `--address IP`, `--port N`: set the address or the port by hand;
- `--check`: is the phone connected?
- `--uninstall`: remove the hooks and the skill, stop the relay.

The hook only sends replies to the phone. To hear you, a session needs the listener: type
`/voice-bridge` in each session you want to talk to.

## Your own server (optional)

Useful if you want one relay for several computers, or access from anywhere without Tailscale.
Any small Linux server with a public IP will do.

1. On the server (Node.js 18+ is required):
   ```bash
   sudo apt update && sudo apt install -y git curl openssl nodejs npm qrencode && sudo npm i -g pm2
   git clone https://github.com/1nspectorCat/Claudio-Code
   cp -r Claudio-Code/server ~/voice_bridge && cd ~/voice_bridge && bash install-relay.sh
   ```
   It prints a QR code and a line `https://IP:8443|token|pin`. Keep them private.
2. Run `pm2 startup` and the command it prints, so the relay survives reboots. Open TCP port 8443
   in the provider's firewall (and `sudo ufw allow 8443/tcp` if ufw is active).
3. On each computer: `python install.py --server "https://IP:8443|token|pin"`, then scan the QR codes.

To go back to the relay on the computer: `python install.py --local`.

`install-relay.sh` keeps the token and port when run again. Another port:
`PORT=9000 bash install-relay.sh`. If it cannot detect the IP: `IP=x.x.x.x bash install-relay.sh`.
If the server's IP changes, delete `cert.pem` and `key.pem` and repeat steps 1 and 3.

## If something fails

- **The phone does not connect.** Run `python install.py --check`. The phone must be on the same
  Wi-Fi, or signed in to the same Tailscale account. Guest and office Wi-Fi often block devices from
  seeing each other: use Tailscale there. On Windows the firewall must allow Node.js.
- **It worked and stopped after a restart of the router or in another place.** The computer got a
  new address: run `python install.py` again and scan the new second QR code. With Tailscale the
  address never changes.
- **No sound on the phone.** Check that `~/.claude/voice/ON` exists, restart Claude Code, then read
  `readback.log`.
- **The phone says the channel is not listening.** Type `/voice-bridge` in that session again.
- **The relay does not start.** See `~/.claude/voice/relay/relay.err`; on a server `pm2 logs voice-relay`.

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

The phone takes `https://YOUR.SERVER.IP:8443|TOKEN|PIN`; the computer takes the same
line: `python install.py --server "..."`. Port 8443 is only an example.
