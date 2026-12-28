# Claudio Code — how to use it

Claudio Code is a walkie-talkie between your phone and Claude Code sessions on your computer.
You hear the replies in your earphones and answer by voice; the screen is only for when you
want to step in by hand.

## Main screen

**Chat feed.** At the top is the conversation of the current channel: channel replies on the
left, your messages on the right marked "sent". Bubbles are folded to three lines.
- tap a bubble — expand or fold it;
- the ▶ icon on a reply — listen to it;
- long press a reply — a menu: copy the text or listen from that point on;
- the arrows in the header — expand or fold the whole conversation at once.

The conversation is also kept on the phone, so it survives a relay restart (the relay keeps
history only in memory).

**The circle is both the talk button and the status.** Its colour and label tell you what is
going on:
- "online" — tap to open the microphone;
- "listening" (a solid orange circle) — speak; a tap sends what you said;
- "playing" (a dark circle with an orange ring) — a reply is playing; tap to pause, tap again to resume from the same spot;
- "reply · name" — a gap between two channels; a tap answers the one that just finished;
- "sent", "mic asleep", "offline", "waiting for headphones" — what they say;
- LONG press on the circle — turn the whole radio on or off.

Below the circle: a hint (LONG press it to switch the send mode — on silence or only by the
word and buttons; sending on silence needs hands-free mode or whisper), a "✕ cancel" button while you dictate and "interrupt and talk" while a reply plays.

**Dock at the bottom:** pause/resume (when idle — replay the last reply) and channels. The log is in
settings, under "debug"; the button that turns the radio on or off is there too.
On a low screen (phone turned sideways, keyboard open) the circle is smaller, and the seek and speed
controls may be hidden.

## Channels

The "channels" button opens the list. Each channel has:
- **"active"** — whom you hear. Tick as many as you like: you hear exactly the ticked ones,
  everything else stays silent, including new sessions. Nothing ticked — you hear everyone.
- **"reply"** — talk to this channel specifically. Works for one message, then the usual rule
  applies again.
- **long press on a row** — remove the channel from the list (it comes back when it really
  replies). A removed channel stops being the recipient and is not shown in the header after
  a restart.
- Status in words: "working · N min" (you asked, no reply yet), "replied · N min ago",
  "not listening" (the session's receiver died — messages wait in the queue), "off".
- The top line says which channels you are working with right now.

Three buttons above the list:
- **"✎ edit"** — tick mode: you see every channel the relay knows, including removed ones.
  Tick the ones to keep — you can bring back or remove several at once.
- **"↻ refresh"** — re-read the list from the relay.
- **"✕ close"** — close the panel.

**A session after context compaction.** When Claude Code compacts the context it gives the
session a new id, and for the radio that is a new channel. If the old channel with the same
name was active and has been silent for five minutes, the radio moves your choice to the
continuation and says "channel such-and-such continues".

**Recipient rule:** your answer always goes to whoever spoke last. Nothing needs pinning.
Exceptions: a fresh manual choice with the "reply" button, single-channel mode, and whatever
you have already started dictating.

## Voice

- **"send"** — send what you dictated. It works in hands-free mode ("advanced" in the settings)
  or with whisper; otherwise send with a second tap on the circle or with the headset button.
  Say it as a phrase of its own, after a short pause: "send", "send it", "send please" or
  "send now". Inside a sentence ("I'll send it tomorrow") it does not send.
- **"cancel"** — said on its own: erase the draft.

Switching channels by voice ("which sessions", "switch to the second") is Russian-only for now;
in English, pick the channel on the screen.

**Русский язык.** Settings → "Русский язык / Russian" (also on the first-launch screen) switches
the screens, speech recognition, spoken cues and voice commands: «отправляй» sends, «отмена» erases
the draft. Replies need a voice that reads Russian. New installs have one; if you installed earlier, run on the computer
`python install.py --voice en-US-EmmaMultilingualNeural`: it reads both Russian and English.

**Agree on a code word.** The microphone hears everyone around you, and nothing in the app can tell
your voice from another. At the computer, type to Claude something like: "the code word for voice
is ...; remember it". The voice bridge skill asks Claude not to delete, overwrite, push, pay or
send anything outside by voice without that word. It is a rule Claude follows, not a lock: keep
Claude Code's own permission prompts on for such things.

If you have nothing to say, just stay quiet: after 70 seconds without a word the microphone
goes to sleep by itself.

## System phrases and replies

A system phrase ("sent to such-and-such", "channel is not listening") never plays over a
reply. If it arrives while a reply is playing, the reply freezes, the phrase plays alone, and
the reply continues from the same spot. The send confirmation names the channel the message
went to.

## Gap between channels

When two channels reply back to back, after the first one the radio says "reply to X, next,
Y" and waits for you. Start talking — the queue waits until you finish. Send — the next reply
plays right away. Nothing to say — press "next track" on your headset and the next channel plays.

## Many channels at once

- **Active channels.** By default you hear all channels. In the channel list, "make active" picks
  the ones you work with; "hear all channels · reset choice" goes back to everything.
- **Catch up one by one.** With at least one active channel, the channel list shows
  "▶ catch up one by one". It plays the latest reply of each active channel in turn and waits
  for your answer; stay silent until the mic sleeps, or tap "skip ›" / "next ›", and it moves on.
  Channels silent for over a day are left out.
- **Reply to all.** When two or more sessions have spoken in the last 3 hours and are still waiting
  for your answer, the main screen shows "↩ reply to all (N)": it walks you through them in turn.
- **Hide a channel.** Long press a channel to take it out of the list. It comes back by itself
  with its next reply, or tick it again under "✎ edit".

## Settings

A few plain-language switches: headphones only, name the channel before a reply, voice cues,
send on silence. Below them, "advanced" (relay address, whisper, hands-free mode, recording
source, catch-up) and "debug" (log).

First start: the installer on your computer opens a page with a QR code, the phone scans it, and
the config sets itself up.

## If something is wrong

- **The radio is silent after a tap.** After 2.5 seconds it says the reason aloud ("put on
  your headphones", "can't play") and writes it to the log.
- **"Channel is not listening".** The session's receiver on your computer died; messages are
  not lost, they wait in the queue and arrive when it comes back.
- **Offline.** Replies pile up on the relay and arrive when you reconnect — the radio says
  "replies waiting".
- **Log** (bottom right button) — everything is there: which phrases played, where a message
  went, why sound did not start.
