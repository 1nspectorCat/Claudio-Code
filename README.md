# Claudio Code

A hands-free walkie-talkie for [Claude Code](https://claude.com/claude-code): your Claude Code
sessions speak their replies into your earphones, and you answer by voice from an Android
phone — while walking, riding or cooking.

**Multi-session by design.** It works the same with one session or with ten running at once:
every session is a channel, replies queue up instead of talking over each other, your answer goes
to the session you just heard, and one tap walks you through the sessions waiting for you.

```
Claude Code (your computer)                 your server (any VPS)        phone
Stop hook voices the reply   ── HTTPS ──▶  relay.js (Node, port 8443) ◀── Claudio Code app
and posts the audio to the relay           session queues, /utt, WSS      plays replies, sends voice
```

Port 8443 is only an example: the relay listens on whatever port you put in its `config.json`.

There is no shared server: everyone runs their own small relay, and the developer receives
nothing. Two outside services are involved: reply text is sent to Microsoft's online
text-to-speech (edge-tts) to be voiced, and by default your speech is recognized by Android's
speech recognizer, which may send the audio to Google or your phone vendor. With
[whisper on your own server](docs/SETUP.md#whisper-optional-advanced) your speech is recognized
there instead. Details: [PRIVACY.md](docs/PRIVACY.md).

## What it does

- Plays each session's reply in your earphones as soon as it is ready.
- You answer by voice; the message lands in the session that spoke last (or the one you picked).
- Tap the big button (or your headset button) to talk, tap again to send. In hands-free mode or
  with whisper you can also just say **"send"**; **"cancel"** drops the draft. A voice command
  works only as a phrase of its own ("send", "send it", "send please", "send now"; "cancel"), so
  "I'll send it tomorrow" never sends by accident.
- Several sessions = several channels: choose which ones you hear, and which one you answer.
- Catch up one by one: the radio plays the latest reply of each active channel in turn and waits
  for your answer before moving on; "reply to all" walks you through the sessions waiting for you.
- System phrases are short and never talk over a reply; the reply pauses and resumes.

## Quick start

You need: a Linux server with a public IP (the cheapest VPS is fine), an Android 8+ phone and a
computer with Claude Code.

**Server**

1. Install the tools (Node.js 18+ is required; if `node -v` is older, install Node from
   [NodeSource](https://github.com/nodesource/distributions) and drop `nodejs npm` from this line):
   ```bash
   sudo apt update && sudo apt install -y git curl openssl nodejs npm qrencode && sudo npm i -g pm2
   ```
2. Install the relay:
   ```bash
   git clone https://github.com/1nspectorCat/Claudio-Code
   cp -r Claudio-Code/server ~/voice_bridge && cd ~/voice_bridge && bash install-relay.sh
   ```
   It prints a QR code for the phone and a config line for the computer. Keep this output private:
   it contains your token. (If it cannot detect the IP: `IP=x.x.x.x bash install-relay.sh`.)
3. Run `pm2 startup` and then the command it prints, so the relay survives reboots. Open TCP port
   8443 in your provider's firewall (and `sudo ufw allow 8443/tcp` if ufw is active).

**Phone**

4. Install the APK from [Releases](https://github.com/1nspectorCat/Claudio-Code/releases/latest) and
   scan the QR code with the camera, then confirm the server. If the camera does not open the link,
   copy the `https://...|token|pin` line to the phone and tap "paste from clipboard" in the app.

**Computer** (Windows: run everything in Git Bash)

5. Install the prerequisites (on Linux, install `python3`, `ffmpeg`, `curl` and `git` with your package
   manager):
   ```bash
   # Windows (run this one in any terminal, then open Git Bash)
   winget install Git.Git Python.Python.3.12 Gyan.FFmpeg
   python -m pip install edge-tts

   # macOS
   brew install python ffmpeg
   python3 -m pip install --user --break-system-packages edge-tts
   ```
6. Copy the voice hook and the skill:
   ```bash
   git clone https://github.com/1nspectorCat/Claudio-Code
   mkdir -p ~/.claude/voice/bridge ~/.claude/skills
   cp Claudio-Code/desktop/readback.py ~/.claude/voice/
   cp -r Claudio-Code/desktop/skill/voice-bridge ~/.claude/skills/
   ```
7. Connect it to your relay. Replace the first line's `{...}` with the config line the installer
   printed, and `user@SERVER_IP` with your server login:
   ```bash
   echo '{...}' > ~/.claude/voice/bridge/config.json
   scp user@SERVER_IP:voice_bridge/cert.pem ~/.claude/voice/bridge/
   touch ~/.claude/voice/ON
   ```
   The `ON` file switches the voice on; without it the hook does nothing.
8. Add the Stop hook to `~/.claude/settings.json` (create the file if it does not exist, merge if it
   already has `hooks`). Use `python3` instead of `python` on macOS and Linux:
   ```json
   {
     "hooks": {
       "Stop": [
         { "hooks": [ { "type": "command", "command": "python ~/.claude/voice/readback.py", "async": true } ] }
       ]
     }
   }
   ```

**Talk**

9. Restart Claude Code and type `/voice-bridge` in a session (allow the background command if asked).
   You should hear the reply in your earphones.
10. Tap the circle in the app, say "hello", tap the circle again to send.

No sound? Check that the `ON` file exists, then look at `~/.claude/voice/readback.log` on the computer.

Details: [SETUP.md](docs/SETUP.md). How to use the app: [GUIDE.md](docs/GUIDE.md).
Privacy: [PRIVACY.md](docs/PRIVACY.md).

## Speech recognition

By default the app uses Android's own speech recognizer (English, en-US). Optionally you can
run whisper.cpp on your server for better recognition in noise (`transcribe.js`, "advanced" →
Whisper in the app). Whisper detects the language automatically; to pin it, set
`WHISPER_LANG` (see [SETUP.md](docs/SETUP.md#whisper-optional-advanced)).

## In development

A multi-provider hub: one server that runs coding sessions on any subscription you already have
(Claude, Gemini, OpenAI and others), with channels created from the phone and a lead model handing
routine work to cheaper ones. It works in the author's own setup today; the app screens for it are
hidden in this build until the hub server is cleaned up and published.

## Requirements

- Android 8+ phone; Bluetooth earphones or a headset are recommended (without them replies play
  aloud; in the settings you can make them wait for headphones instead).
- Claude Code on a computer, a small server you control.

## License

MIT, see [LICENSE](LICENSE).
