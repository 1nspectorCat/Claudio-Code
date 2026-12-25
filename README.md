# Claudio Code

A hands-free walkie-talkie for [Claude Code](https://claude.com/claude-code): your Claude Code
sessions speak their replies into your earphones, and you answer by voice from an Android
phone — while walking, riding or cooking.

**Multi-session by design.** It works the same with one session or with ten running at once:
every session is a channel, replies queue up instead of talking over each other, your answer goes
to the session you just heard, and one tap walks you through the sessions waiting for you.

```
your computer                                                          your phone
Claude Code ─▶ voice hook ─▶ relay (a small local program) ◀── Wi-Fi ──▶ Claudio Code app
                                                           or Tailscale  plays replies, sends voice
```

**No server needed.** One command installs everything on the computer where Claude Code already
works. A server of your own is [optional](docs/SETUP.md#your-own-server-optional).

Everything runs on your own devices, and the developer receives nothing. Two outside services are involved: reply text is sent to Microsoft's online
text-to-speech (edge-tts) to be voiced, and by default your speech is recognized by Android's
speech recognizer, which may send the audio to Google or your phone vendor. With
[whisper on your own Linux server](docs/SETUP.md#whisper-optional-advanced) your speech is recognized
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

You need a computer with [Claude Code](https://claude.com/claude-code) and an Android 8+ phone.

**1. On the computer**, in a terminal:

```bash
git clone https://github.com/1nspectorCat/Claudio-Code
cd Claudio-Code
python install.py
```

On macOS and Linux type `python3` instead of `python`. No Git or Python on Windows? First run
`winget install Git.Git Python.Python.3.12` and open a new terminal.
If Windows asks whether Node.js may use the network, click **Allow**.
The first run downloads about 100 MB: one minute on a fast computer, up to ten on a slow one.

**2. On the phone.** The installer opens a page with two QR codes. Scan the first one to download
and install the app, scan the second one to connect it. (The app's first screen may mention a server
script: you do not need it.)

**3. Talk.** Restart Claude Code and type `/voice-bridge` in a session. You hear the reply in your
earphones. Tap the circle, say "hello", tap it again to send. Before you use it outdoors, agree on a
[code word](docs/GUIDE.md#voice): the microphone hears other people too.

**Outside the house.** On the same Wi-Fi it works right away. To use it on the street, install
[Tailscale](https://tailscale.com/download) (free for personal use) on the computer and the phone,
sign in to the same account on both, run `python install.py` again and scan the new second QR code.

Something is wrong? `python install.py --check` says whether the phone is connected and what to do.
To remove it: `python install.py --uninstall`.

Details: [SETUP.md](docs/SETUP.md). How to use the app: [GUIDE.md](docs/GUIDE.md).
Privacy: [PRIVACY.md](docs/PRIVACY.md).

## Speech recognition

By default the app uses Android's own speech recognizer (English, en-US; Russian after you turn on
"Русский язык / Russian" in the settings). Optionally you can
run whisper.cpp on your own Linux server for better recognition in noise (`transcribe.js`, "advanced" →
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
- Claude Code and Python 3.9+ on a Windows, macOS or Linux computer. The computer must be on while
  you talk: that is where Claude Code works.
- Installer tested on Windows 11 and Ubuntu 24.04. macOS uses the same installer but has not been
  tried yet: please open an issue if something breaks.

## License

MIT, see [LICENSE](LICENSE).
