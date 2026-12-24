# Privacy Policy — Claudio Code

*Last updated: 2026-12-24*

Claudio Code is a self-hosted voice walkie-talkie for AI coding sessions. The app's
own network connections go to a relay that you install and run yourself, on your own
computer or on your own server.
Speech services around it involve third parties, described below.

## What the app records

The app records microphone audio **only while dictation is active** (a
foreground-service notification with a microphone badge is always visible
while it can listen). How it is turned into text depends on your settings:

- **Default: Android's speech recognizer.** The audio is handled by the speech
  service installed on your phone, which may send it to Google or your phone
  vendor under their privacy policy. The app sends the resulting text to your relay.
- **Whisper (optional).** The app records the audio and sends it over TLS to your
  relay, where whisper.cpp on your own server recognizes it.

## Replies being read aloud

The hook on your computer (`readback.py`) sends the text of each reply to
Microsoft's online text-to-speech service (through `edge-tts`) to create the audio.
The audio then goes to your relay and your phone.

## What the developer collects

**Nothing.** The app contains no analytics, no advertising SDKs, no crash
reporting, and no developer-operated backend. The developer of this app never
receives your audio, your text, your token, or any telemetry.

## Where your data lives

- Reply audio, dictation and their text: kept on **your** relay (your computer, or your
  server if you chose one) and in the app on your phone.
- Settings (relay address, access token, certificate fingerprint): stored
  locally on the device in app-private storage, excluded from cloud backup
  (`allowBackup=false`).

## Data sharing

The developer shares nothing, because the developer receives nothing. The third
parties involved are Microsoft (text of replies, for speech synthesis) and, with the
default recognizer, Google or your phone vendor (your dictation audio). Claude Code
itself receives your messages as it would if you typed them.

## Permissions

- **Microphone** — dictation to your AI sessions; active only during use.
- **Bluetooth** — headset microphone and buttons.
- **Notifications / Foreground service** — the always-visible status of the
  radio, required by Android for background microphone use.

## Contact

Questions: open an issue in the project repository.
