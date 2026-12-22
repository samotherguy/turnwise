# turnwise

Turn by turn: who spoke, what they said, in the words they used.

Self-hosted meeting transcription for conversations that switch between Hindi and English mid-sentence. Record on your phone or drop in a file, and your own GPU turns it into a transcript that says who said what, in the words they actually used: Hinglish written in Latin script, an English line under each turn, speakers named once and recognised in every later recording, plus a title, summary and action items. Nothing leaves your machines, unless you choose to have Claude answer a chat question. (The store builds of the apps open on a public [demo server](demo) until you point them at your own.)

I built it after noticing what transcription tools do with conversations that switch between Hindi and English: they either force the whole thing into English, write it in Devanagari, or send the audio to someone else's cloud. What I wanted was narrower than "AI meeting notes": capture who said what, verbatim, in the script people actually type in, and be able to ask questions about it later from Claude Code.

<p>
<img src="docs/android.gif" width="270" alt="The Android app: the Listen tab with the Cardputer as the source and Frito and Ramona asleep in the recorder card, the notes list with the cats chatting, a note whose transcript highlights each turn as it plays, a chat answer with the moments it drew on, and Settings showing the GPU box and the LLM box online with their Wake and Off buttons">
&nbsp;
<img src="docs/app.gif" width="270" alt="The phone app: the home screen with two small monsters taking turns to talk, a transcript with each speaker in their own colour, then a chat question answered from the recordings with the turns it used listed underneath, and one of them playing in a small player with the words on screen">
&nbsp;
<img src="docs/demo.gif" width="560" alt="A short two-person Hinglish meeting transcribed from the command line: speakers, timestamps, the Hinglish line and an English line per turn, summary and action items">
</p>

The native Android app, the web app, and the command line. The recordings in the clips are made up.

A turn in the transcript looks like this:

```
[00:12:41] **Priya:** Haan toh basically hum log Monday ko dobara milenge, tab tak draft ready ho jayega.
> Yes, so basically we will meet again on Monday; the draft will be ready by then.
```

## What it does

- **A native Android app that is always listening.** It keeps the last hours of audio in a rolling buffer on the phone, so you can send a conversation after it happened: pick the moment on a loudness wave, play it, send it. The whole of Turnwise is native in the app too: notes, transcripts that follow along as they play, the chat, settings, a home-screen widget, and "send the last 15 minutes" in the notification. See [The Android app](#the-android-app).
- **An iPhone app** with the same screens, written once in Compose Multiplatform and shared with Android, plus Listen with a Home Screen widget and a Control Center toggle. See [The iPhone app](#the-iphone-app).
- **A keyboard for talking instead of typing**, on both phones: say it, tap ✓, and tidy text goes into whatever app you are in, Hinglish included. It runs on the phone, or on the server for the better clean-up. See [The Turnwise keyboard](#the-turnwise-keyboard).
- **Try it without a server.** The store builds open on a small demo on Cloudflare Workers with made-up meetings and a weaker AI, so people can see the app before setting up their own. See [`demo/`](demo).
- **Copy and share.** Copy a whole transcript or only the turns you pick, share a note as a Markdown file to any app, and copy an answer from the chat with its sources.
- **A pocket recorder for the days the phone stays away.** An M5Stack Cardputer (an ESP32 handheld with a microphone and a card slot) listens all day into a ten-hour rolling buffer and shows up as a second source on the app's Listen tab: pick the last 15 minutes to 2 hours and it is pulled over Wi-Fi and sent like any recording. It also carries a few small apps of its own. See [`cardputer/`](cardputer).
- **The GPU box can stay off.** An old phone running postmarketOS sits on the tailnet as a "waker": it wakes the machine over Wake-on-LAN when the app, a browser or the Cardputer needs it, and shuts it down again. The app only wakes it for the screens that need it. See [`waker/`](waker).
- **Record or upload.** A phone-installable web app (PWA) on your Tailscale network: tap to record, share a file from any app, or upload several large files at once with progress. The note's date comes from the file, not the upload.
- **Noise removal** for phone recordings in cafés and cars, with the attenuation capped so quiet, far-away speakers are not silenced.
- **Speaker detection** with voice memory: name "Speaker 2" once and the same voice is named automatically in future recordings.
- **Hinglish the way people type it**, with an English translation per turn and the raw recognition kept alongside.
- **Title, summary and action items** generated from the content.
- **Folders, a date view, and dedupe by content hash**: re-sending a file you already transcribed just opens it, whatever it is called.
- **A chat that answers from the recordings** and shows the moments it drew on: tap one and it plays, with the words on screen. Across everything or inside one note, with sessions kept. Answered by the local model or, for the owner, by Claude Code on their own subscription.
- **Every voice has a colour.** Each person gets a hue, the same in the transcript, the chat sources and the player, so who said what reads at a glance. Two cats, Frito and Ramona, drawn from the real ones, act out what the app is doing on every page.
- **Fast on a phone over a tunnel.** Screens paint before the server answers, going back is instant and keeps your place, and no request hangs: after twenty seconds you get a retry banner.
- **A Claude Code skill** so that "what did we decide about the draft last week?" is answered from the transcripts.
- **One engine** behind the web app, the CLI and the bulk importer, so every path produces the same note.
- **Runs as a service**: starts on boot, frees the GPU when idle, resumes interrupted jobs after a restart.

## Architecture

<img src="docs/architecture.svg" alt="System architecture: the Cardputer pocket recorder feeds the phone app over Wi-Fi; the Android or iPhone app, with its dictation keyboard, and the web app reach Tailscale Serve over HTTPS; it adds the visitor's login and proxies to a FastAPI service on the Turnwise machine. The API queues jobs for one GPU worker, which writes notes to disk and sends the turns that contain Hindi to an LLM (Qwen4 on llama.cpp, or any model through Ollama), optionally on a second machine woken over Wake-on-LAN. A waker phone on the tailnet wakes and shuts down the machines. A chat engine reads the notes and answers with the local model or, for the owner, with Claude Code. Claude Code's skill and the CLI call the API locally. The API also takes keyboard dictation at /api/dictate.">

1. **Phone.** The Android or iPhone app keeps a rolling buffer and sends a stretch you pick, a file you share to it, or the last minutes from the Cardputer. The web app records or uploads in the browser. With "On this phone" switched on, the app skips the rest of this list and makes the note on the device (item 12 under the app).
2. **Tailscale Serve** terminates HTTPS on :8446 and stamps every request with the visitor's tailnet login, overwriting anything a client sent.
3. **FastAPI** turns that login into a notes root (yours, or a guest's own), stores the upload and queues a job. It also serves the web app and the REST API both apps use.
4. **One GPU worker** runs one job at a time: ffmpeg, DeepFilterNet on the CPU, pyannote and Qwen3-ASR on the GPU, then matching against known voices.
5. **The LLM pass** rewrites the turns that contain Hindi as Hinglish and English, copies the English ones, and writes the title, summary and action items: Qwen4 on llama.cpp, or any model through Ollama, on the same GPU or on a second machine that is woken over Wake-on-LAN and powers itself off when idle.
6. **Each note is a folder**: the audio, meta and status, `transcript.json`, `transcript.md` and the chat index.
7. **A question** retrieves turns with bge-m3, is answered by the local model, and cites the turns it used; tap one to play it.
8. **The owner can ask Claude instead.** The retrieved turns then leave the tailnet, which is the only path that does.
9. **Claude Code's skill and the CLI** call the API on the same machine with no login header, so they act as the owner.
10. **The Cardputer** is a pocket recorder that listens all day into a 10-hour rolling buffer on its card. The app pulls the minutes you want over Wi-Fi and sends them like any recording. See [`cardputer/`](cardputer).
11. **The waker phone** is an old phone running postmarketOS, always on, on the tailnet: it wakes the GPU machine over Wake-on-LAN when the app or a browser needs it, and shuts it down again, so the box can be off most of the day. See [`waker/`](waker).

The diagrams are drawn by [`docs/diagrams/build.py`](docs/diagrams/build.py), which refuses to write one whose lines do not start and end on a box or that cross a box or each other.

## How a recording flows through

1. **Convert and clean.** ffmpeg makes a mono WAV. DeepFilterNet3 removes background noise in two-minute chunks in parallel on the CPU, attenuation capped at 30 dB by default. On by default; it can be turned off in Settings, and per job, for clean recordings.
2. **Who spoke when.** pyannote `speaker-diarization-community-1` runs on the GPU and returns exclusive speaker turns plus one voice embedding per speaker.
3. **What was said.** Qwen3-ASR-1.7B transcribes one clip per speaker turn, eight at a time, prompted with a romanised Hinglish sentence so English words stay in Latin script. Each clip's output is capped at 512 tokens (`ASR_MAX_NEW_TOKENS`): a clip caught in a repetition loop used to run to 3,072 and hold up its whole batch, and the cap took a 36-minute meeting's transcription from 914 s to 270 s with every other clip's text unchanged. (The code also has a mode that transcribes three-minute windows and times each word with Meta's MMS aligner; it is not wired in.)
4. **Who is this.** Each speaker's embedding is compared (cosine) with the voices stored in `speakers.json`. Above the threshold the name is applied. Naming a speaker in the app stores that voice, keeping the last ten samples per person.
5. **Rewrite and summarise.** Only the turns that contain Hindi go to the LLM; English turns are copied as spoken, which used to be most of the model's work. [`gate.py`](gate.py) finds Devanagari with a regex and Hindi typed in Latin letters ("Kya tha?") with a small character n-gram classifier trained on your own notes (`gate.py train --before <date>`): on 528 held-out turns it sends 99% of the Hindi ones and 7% of the English ones needlessly. The model file holds words from your meetings, so it stays beside the notes, never in the repo; without it every turn goes to the LLM. Recogniser loops are collapsed first. The LLM, with structured JSON output, rewrites each Hindi turn as Latin-script Hinglish and translates it to English, fifteen turns per request. A second pass writes the title, summary and action items, reducing long transcripts chunk by chunk first. The raw recognition is kept in the note and shown under an "Original" tab.
6. **Store.** `transcript.md` for humans and Claude, `transcript.json` for code, `meta.json` with the SHA-256 of the source file.

Models load lazily, stay resident between jobs, and unload after ten minutes idle. If the LLM runs on the same GPU through Ollama, the speech models are unloaded before the LLM pass and reloaded on the next job; if it runs on another machine (below), nothing is ever evicted.

### Why these models

| Step | Choice | What I tested |
| --- | --- | --- |
| Speech recognition | Qwen3-ASR-1.7B | faster-whisper large-v3 on the same Hinglish phone clip misdetected the language as Malay and translated instead of transcribing. Kept as `ASR_BACKEND=whisper` for English-only use. |
| Diarization | pyannote community-1 | The best open diarizer, and its output includes the embeddings the voice memory needs. Gated on Hugging Face (free, CC-BY-4.0). |
| Word timing | none yet | Turns carry start and end times. The unused window mode times each word with torchaudio's MMS aligner, because Qwen's own aligner has no Hindi. |
| Noise removal | DeepFilterNet3 static binary | No Python dependencies, fast on CPU. Full-strength suppression removed quiet speakers, hence the cap. |
| On the phone | Qwen3-ASR 0.6B and 1.7B as Q8 GGUF on llama.cpp (OpenCL), pyannote segmentation plus WeSpeaker through sherpa-onnx, Qwen3.5 2B for summaries | Measured on an S24 Ultra: the 1.7B is the box's quality at a third of real time but needs 5 GB, so the 0.6B is the default; Q4_K_M files die on the Adreno's OpenCL, Q8_0 and Q4_0 run; sherpa's clustering at 0.6 matched the box's speaker count best. Qwen3-ASR left to guess the language per window called Hindi TV Chinese, so it is told the language. |
| Hinglish and summaries | Qwen4-35B-A3B on llama.cpp, on a second machine; Ollama with `qwen3.5:9b` is the default | On a 12 GB card Qwen4 generates about 34 tokens/s against 39 for `qwen3.6:35b-a3b`, but with the Hindi gate the translation step of a 36-minute meeting fell from 1,221 s to 342 s, and on eight held-out meetings from about 99 minutes in total to 22. A blind judge preferred the result to what had been stored. Qwen4 sometimes normalises spellings in the Hinglish line and can list too many minor action items. Bigger models improve summaries, not the words or the speakers. |
| Which turns need the LLM | a character n-gram classifier (`gate.py`) | Asking the model itself to skip English turns made clearly worse output. A neural language detector flagged 26% of English turns; this 1.3 MB classifier on the CPU flags 7%. |

## Setup

Tested on Ubuntu with one RTX A2000 (12 GB), Python 3.12, ffmpeg, and Ollama already installed, with the LLM on a second machine of the same kind. A 36-minute meeting takes about 14 minutes end to end:

| Stage | Before the speed-ups | Now |
| --- | --- | --- |
| Noise removal | 80 s | 80 s |
| Who spoke when | 99 s | 99 s |
| Transcription | 914 s | 270 s |
| Hinglish and English | 1,221 s | 342 s |
| Summary | 49 s | 54 s |
| **Total** | **about 39 min** | **about 14 min** |

```bash
git clone https://github.com/samotherguy/turnwise
cd turnwise
bash scripts/setup.sh        # venv, pinned requirements, DeepFilterNet binary, config template, user service
```

Then:

1. Accept the model terms at [huggingface.co/pyannote/speaker-diarization-community-1](https://huggingface.co/pyannote/speaker-diarization-community-1), create a read token, and paste it into `~/.config/audio-notes/env`. Without it you still get a transcript, with one speaker.
2. `ollama pull qwen3.5:9b` (or set `LLM_MODEL` to what you have) and `ollama pull bge-m3` for the chat's retrieval.
3. `systemctl --user restart audio-notes`, then `loginctl enable-linger $USER` so it starts on boot.
4. To reach it from your phone, serve it over Tailscale; the browser microphone needs HTTPS:

```bash
tailscale serve --bg --https=8446 http://127.0.0.1:8470
```

The app serves everything itself, including its display font, so the phone talks to your machine and nothing else. Open the address Tailscale gives you on the phone and add it to the home screen. The installed app gets a "Start recording" shortcut on long-press and appears in the share sheet, so a recording made with the phone's own voice recorder can be sent straight to it. For long meetings use the native recorder and share: a browser tab does not survive the screen locking or a phone call.

### Optional: the waker phone and the Cardputer

Both are documented on their own: [`waker/README.md`](waker/README.md) turns an old Android phone into the always-on node that wakes the GPU machine (postmarketOS, lk2nd, the waker service, the Tailscale ACL trap), and [`cardputer/README.md`](cardputer/README.md) covers building, flashing and using the pocket recorder. Neither is required; without them the GPU machine simply stays on.

### A second machine for the LLM

If you have another box on the tailnet, the LLM pass can live there so the transcription GPU is never shared and the model stays loaded. The setup this is run with is Qwen4-35B-A3B on llama.cpp's server:

```bash
# on the second machine (12 GB GPU and 32 GB RAM)
bash scripts/setup-llamacpp-remote.sh <its-tailscale-ip>
# on the transcription machine, in ~/.config/audio-notes/env
LLM_BACKEND=llamacpp
OLLAMA_URL=http://<its-tailscale-ip>:8090
LLM_MODEL=qwen4-35b-a3b
```

The script installs llama-server as a service bound to that one address, with attention on the GPU, the experts of the first layers in RAM, and the model's built-in draft module on (28 to 34 tokens/s in a short test). A 35B mixture-of-experts model with 3B active parameters runs usefully on a 12 GB card with the rest in RAM; a dense model of that size would not. To use Ollama there instead: `bash scripts/setup-ollama-remote.sh <its-tailscale-ip> qwen3.6:35b-a3b`, then `OLLAMA_URL=http://<its-tailscale-ip>:11434` and that `LLM_MODEL`, without `LLM_BACKEND`. The chat's `bge-m3` embeddings still come from Ollama on the transcription machine unless `EMBED_URL` says otherwise.

That box does not need to stay on. Add `WAKE_MAC=<its wired MAC>` to the env file and the server sends it a Wake-on-LAN packet whenever its LLM server is not answering, at the start of a transcription job (so it boots while the audio is being transcribed) and before any chat answer, then waits up to 150 s for it. On the second machine, `scripts/idle-off.sh` from root's crontab every 5 minutes powers it off after 90 minutes with no LLM request, SSH connection, running container or GPU work. Wake-on-LAN needs a wired port with it enabled in the BIOS and `ethtool <nic> | grep Wake-on` showing `g`; if boot takes two minutes before the LLM answers, an unplugged second NIC is holding up `systemd-networkd-wait-online`.

## Using it

**Web app.** Record, upload, open a note: summary and action items at the top, then the transcript with Hinglish / English / Original tabs, tap a turn to seek the audio, tap a speaker to name them. The "⋯" menu renames, moves to a folder, copies markdown, re-transcribes or deletes. Settings has the voice-match threshold, the denoise toggle, and the list of known voices.

**CLI** (standard library only, talks to the running service):

```bash
.venv/bin/python cli.py transcribe meeting.m4a [title] [--folder F]   # waits and prints the markdown; a known file just prints it
.venv/bin/python cli.py import ~/recordings [--min-seconds 60]       # queue a whole tree; folder = first sub-directory
.venv/bin/python cli.py ask "what did we decide about the draft?" [--note <id>] [--model local|claude]
.venv/bin/python cli.py list | search <words> | show <id> | speakers | reindex
```

**Asking questions.** The Ask button on the home screen (or "Ask about this recording" in a note's menu) opens a chat. Each answer is written only from transcript turns and lists them underneath: who, which recording, when, the Hinglish and the English. Tap one to play that moment in a small player that shows the words turn by turn and links into the full note. Chats are kept as sessions; clear one or start another from its menu. Follow-up questions keep the previous question's material in view, so "and what did she reply?" works.

How it works: every note gets an index of its turns, embedded with `bge-m3` through Ollama together with the note's title (`EMBED_URL`, `EMBED_MODEL`; built when a note finishes and backfilled at startup, or with `cli.py reindex`). A question retrieves the closest chunks, boosts the chunks of any speaker named in the question, adds exact hits for rare words and numbers, and hands the model those turns with references it must cite. References it invents are dropped before you see them; a quoted passage it forgot to cite is matched back to its turn. Every LLM call shares one context size, so the model keeps its cache between questions. On a 12 GB card the local model answers in 30 to 40 seconds; follow-ups are faster.

The owner can switch a question to Claude. That runs the Claude Code CLI in headless mode on the server with `--setting-sources ""` and no MCP servers, so each question costs a few thousand tokens of overhead rather than the account's whole connector catalogue (`CLAUDE_BIN`, `CLAUDE_MODEL`). Be clear about what that means: the retrieved turns and the question go to Anthropic. The local model never leaves the tailnet, and guests never get the Claude option.

**Claude Code.** Copy `skill/` to `~/.claude/skills/turnwise/` and set the path at the top of it. Claude then transcribes files and answers questions about past meetings through the CLI, never touching the GPU itself.

**Speaker maintenance** (`notes_tool.py`):

- `from-vtt <note_id> <file.vtt> --apply`: if a recording comes with a WebVTT subtitle file that carries speaker names (most video-call platforms produce one for a call), this maps the detected speakers to those names by speaking-time overlap and stores their voices. The best way to seed the voice memory. It does not help when several people share one device, since the platform then credits everything to that one account.
- `rematch --apply [--reset=Name1,Name2]`: relabel unnamed speakers across all notes from the current known voices, optionally reconsidering some names. Manual names are never overwritten.
- `repair --apply`: strip hallucinated echoes of the prompt sentence from old transcripts.

Deleting a known voice also untags that name in every note, so the labels can be redone.

## The Android app

[`android/`](android) is a native Kotlin and Compose app on AndroidX. Its screens are Compose Multiplatform in [`android/shared`](android/shared), the same code the iPhone app runs; the only other libraries are sherpa-onnx and a bundled llama.cpp server, both for the on-device mode. It does three things: it listens all the time, so nothing has to be planned; it is a full Turnwise client; and, if you ask it to, it makes the note itself without the box.

<img src="docs/android-architecture.svg" alt="Android app architecture: five Compose screens, mostly shared with the iPhone app, on a shell with the mini player and the two cats; a shared PreviewPlayer and an Api client that talks to the Turnwise server over Tailscale; and an always-on recorder in which a widget and notification drive a foreground RecorderService, a RecordingEngine reading the microphone, a ChunkWriter encoding 30-second AAC chunks, a ChunkStore keeping the last hours, and a ClipExporter that saves clips to Recordings. An opt-in on-the-phone block holds the llama.cpp server with Qwen3-ASR and Qwen3.5 2B and sherpa-onnx for speakers; it gets live audio from the recorder and phone notes from the Api client. The Turnwise keyboard uses the recorder's microphone while it runs.">

1. **RecorderService** holds the microphone as a foreground service and comes back if Android kills it.
2. **ChunkWriter** encodes 30-second AAC chunks at 48 kbps (about 21 MB an hour) and stores one loudness value per second, which draws the wave on the Listen tab.
3. **ChunkStore** keeps the last 1 to 10 hours, pins chunks while they are being previewed or exported, and keeps a meeting that is being recorded however long it runs.
4. **Listen** shows the buffer as a loudness wave, with the talking stretches bright. Quick picks zoom in; tap a bright stretch or drag the handles, play it, then save or send. A switch at the top makes the [Cardputer](cardputer) the source instead: the tab then shows only the device, what it holds, and sends the last 15 minutes to 2 hours from it, found on the Wi-Fi by itself.
5. **ClipExporter** joins chunks without re-encoding into `Recordings/RollingRecorder`. Send uploads that file and opens the note in the app.
6. **One Api client** serves Notes, Ask and Settings: the same REST API as the web app, with the same 20-second cap, and screens that repaint from their last answer while a job runs.
7. **PreviewPlayer** is the one player for previews, saved clips and note audio streamed from the server, so the mini player shows who is talking and skips turn by turn.
8. **The widget** starts and stops listening in one tap; the notification has Stop and "Send last 15 min".
9. **Frito and Ramona**, the two cats, live on every page and act out what the app is doing: chatting, listening, thinking, asleep, or hunting the feather when something good happens. They are rendered from photos of the real cats with FLUX Kontext on the GPU machine and animated as sprites.
10. **Power.** Settings shows whether the GPU machine and the LLM box are on, with Wake and Off buttons that go through the waker phone. When the box is off, going to Notes or Ask, opening a note, or sending a recording wakes it and waits; nothing else does, because Listen is used offline. Settings also carries a guide to the Cardputer.
11. **Live transcript.** A Live button on the Listen tab runs Qwen3-ASR 1.7B on the phone's own GPU (llama.cpp's server, bundled in the app, OpenCL on the Adreno) and shows what is being said as it is said, lyrics-style: the recorder's audio is cut at pauses into short windows and each window becomes a line a few seconds later. The recogniser is told the language is English rather than left to guess it per window (a guess turned Hindi TV into Chinese lines); pinned that way it writes mixed speech as typed Hinglish itself, and any pure Hindi it still writes in Devanagari is transliterated by rules (`Hinglish.kt`), so every line reads the same script. It is a draft to read along; the note still comes from the box. It runs only while it is on and the screen is open, and the two model files (2.5 GB) download once from the box (`static/models/`).
12. **On this phone.** Settings → Transcribe → "On this phone" makes the note on the device with nothing leaving it: speakers (pyannote segmentation plus a speaker-embedding model through sherpa-onnx), one Qwen3-ASR call per turn on the GPU, Hindi normalised to typed Hinglish, and a summary with title and action items from Qwen3.5 2B. Phone notes sit in the same list with an "On phone" badge, open in the same screen, play, take speaker names and answer Ask with the 2B. Each carries "Redo on the box" to get the full version (English column, better speakers) and be replaced by the box's note. It is a visible job with a notification, checkpointed so a kill resumes where it was, and it waits while a call is active or memory is short. Measured on an S24 Ultra: the 0.6B speech model is the default (about 2 GB while running, roughly 25 minutes per hour of audio); the 1.7B is a setting for when the phone has 5 GB free. Settings → On-device models downloads the files (4.5 GB in all) from the box or any URL you set.

Record on the Notes tab marks a start in the buffer and sends from there when you stop, so you can lock the phone or leave the app mid-meeting. Sharing an audio file from any app uploads it.

**Build and install** (JDK 17 and the Android SDK; the Gradle wrapper fetches the rest):

```bash
cd android
./gradlew assembleFullDebug testFullDebugUnitTest
adb install -r app/build/outputs/apk/full/debug/app-full-debug.apk
```

There are three flavours. `full` is the app with everything, including the call-capture experiment (an accessibility service, which Play's policy forbids for call recording and Play Protect refuses to sideload, so it goes on with `adb install`). `play` (`assemblePlayDebug`) is the store build: the same app without that service and with none of your addresses, opening on the public [demo server](demo) until you set your own. `demo` (`assembleDemoDebug`) installs beside it as "Turnwise Demo" with its own
package name and talks to the server's demo account, so you can show the app to people without a single real meeting
on screen. The demo account is a small proxy in front of the server that fixes the login to `demo@turnwise`
(kept outside this repo), published on its own Tailscale Serve port; the demo flavour's
address is `turnwise.demo.url` in `local.properties`, defaulting to the full address with port 8448.

Put your addresses in `android/local.properties` before building (`turnwise.url=https://<box>.<tailnet>.ts.net:8446`, `waker.url=https://waker.<tailnet>.ts.net:8491`); they become the app's defaults and can still be changed in Settings. Then, in the app: Settings → Server → your Tailscale Serve address (the phone must be on the tailnet), Listen → Start, and allow unrestricted battery use when it asks. To have the widget, long-press the home screen and add "Turnwise". The waker address in Settings defaults to the waker phone's tailnet name; the Cardputer address is blank, meaning "find it on the network".

**Its limits.** Android does not let a microphone service start itself from the background, so after an update or a reboot the app has to be opened once (the notification says so). Detecting that another app has taken the microphone relies on Android's own signal: some phones send exact digital silence in a quiet room, so silence alone is not treated as a takeover. The package is still `com.rollingrecorder`, from its first life as a recorder; renaming it would wipe the buffer and settings of an installed copy.

## The iPhone app

[`ios/`](ios) is the Xcode project around the shared screens: Notes, a note, Ask, Record, folders and the waker look and work as on Android. It adds Listen, a rolling buffer in the same chunk layout as the Android app, started and stopped from the app, a Home Screen widget or Control Center, and the Turnwise keyboard. iOS gives an app no way to start the microphone again after it is swiped away or the phone restarts, so opening the app does that. Call capture, the Cardputer and the on-device meeting models stay Android only. Build and signing are in [`ios/README.md`](ios/README.md).

<img src="docs/apps-architecture.svg" alt="How the two apps share code: shared/commonMain holds the Compose Multiplatform screens, onboarding, dictation settings and the cats, and interfaces each app fills in. The Android app adds the always-on recorder, an input-method keyboard, the Android-only on-device models, call capture and the Cardputer, and its Api client, settings and share sheet. The iPhone app adds the listener with its widget and Control Center toggle, a keyboard extension that hands off to dictation in the app, and a Ktor client, settings and share sheet. Both talk REST to your Turnwise server; store builds talk to the demo server on Cloudflare Workers.">

## The Turnwise keyboard

A keyboard for both phones that turns speech into the text you would have typed: no "um"s, self-corrections applied, punctuation and lists in place, Hindi and English mixed freely. Tap the mic, talk, watch the words come in, tap ✓. On Android the keyboard uses the microphone itself. An iPhone keyboard may not, so the first time in a while it opens the Turnwise app, which keeps the microphone ready in the background for an hour (5 minutes, or until you end it, in Settings) while you carry on where you were.

By default the phone does the work: Android's or Apple's recogniser, and on iPhones that have it Apple's on-device model for the clean-up. "Transcribe on: Turnwise AI" sends each burst to `POST /api/dictate` on your box instead, which is better at Hinglish, and falls back to the phone if the server is slow or away. Longer dictation is sent in pieces while you talk, so the wait at the end stays short. The route is described in [`docs/specs/dictation-endpoint.md`](docs/specs/dictation-endpoint.md) and implemented in [`dictate.py`](dictate.py).

### On a Mac

**Turnwise Dictation** is the same thing for every app on a Mac (macOS 26, Apple chip): hold Right Option, talk, let go, and the text lands at your cursor. Hold Shift as well to say what to change in what's already there. [Download it](https://github.com/samotherguy/turnwise/releases), or build it from `ios/Mac` ([how it works](ios/README.md#turnwise-dictation-for-the-mac)).

## More than one person

Anyone you add to your tailnet can use the app with their own notes. Tailscale Serve stamps each request with the visitor's login and overwrites any header a client sends, so the server needs no login of its own: requests with your login, or with none (the CLI and the Claude skill run locally), use your notes; every other login gets its own root under `~/notes/audio-users/<login>/` with its own voice memory, settings and theme. A note id only resolves inside the requester's root, so nobody can open anyone else's notes, and the CLI and skill never see the other roots. Set `OWNER_LOGIN` in the env file to your tailnet login.

Everyone shares the one GPU queue. Each person picks their own look in Settings; there is a pink theme besides the classic one.

By default a new tailnet member can reach everything on your machines, not just this app. An access rule in the Tailscale admin console limits them to the one port:

```json
{"action": "accept", "src": ["their@login"], "dst": ["your-machine:8446"]}
```

## Where it is honest about its limits

- **Speaker attribution is the weakest link**, as in every tool of this kind. The diarizer over-splits: one person can come back as two speakers in a long call, and short interjections ("okay", "correct") land in a mixed cluster. Naming a voice in three or four recordings makes matching robust; telling the diarizer how many people were in the room would help more and is not wired up yet.
- **The Hinglish line is a rewrite.** The LLM re-scripts and translates; it does not hear anything. A small model occasionally tidies a filler word. The raw recognition is always kept.
- **The Hindi gate misses about one Hindi turn in a hundred.** That turn is copied as spoken, with no English line under it. Retrain the gate on your own notes (`gate.py train --before <date>`, using notes from before it was switched on) as they grow.
- **Qwen echoes its prompt** on silent stretches, producing the context sentence as if someone said it. These are stripped wherever they appear, and `repair` cleans older notes.
- **No login.** Access control is the tailnet. Do not expose it further without putting something in front.
- **The chat is retrieval, not reading.** The model sees the turns that matched, about two questions' worth, not the whole corpus. A question about something phrased very differently from how it was said can miss; the list of recordings in the prompt lets the model say which recording exists but was not retrieved.
- **Renaming a note** keeps its old title in the search index until the next restart or `cli.py reindex`.
- **One worker, one GPU.** Jobs queue. Fine for one person, not for a team.
- **Tested on one machine and one language pair.** Qwen3-ASR covers 52 languages, but the prompt, context sentence and LLM instructions are written for Hindi and English.

## Future work

Things I would do next, roughly in the order they would help:

- **Speaker-count hint** at upload or record time, passed to the diarizer. The cheapest attribution gain available.
- **Verbatim guard**: when a turn's Hinglish drifts too far in length from the raw recognition, keep the raw words and flag the turn.
- **A/B the Hinglish fine-tune of Qwen3-ASR** ([Srota](https://discuss.huggingface.co/t/open-source-hinglish-asr-fine-tuned-from-qwen3-asr-0-6b-15-85-wer-on-conversational-test/176416), 0.6B) against the 1.7B base on real phone clips. The only open lever on word accuracy.
- **Local LLM fallback** when the remote LLM is unreachable, so the note still gets its Hinglish lines.
- **Subtitle auto-import**: drop a `.vtt` next to the recording and have names seeded without a command.
- **Second worker** on a second GPU for bulk imports.
- **Streaming answers** in the chat, token by token, instead of waiting for the whole reply.
- **Word-level subtitles** in the player: the aligner already has word times; storing them would make the highlight follow each word.
- **Bengali.** Qwen3-ASR was not trained on it: told the language it writes the script with about seven words in ten right, left alone it writes Bengali sounds in Devanagari. A fine-tune on the open Bengali sets (Bengali.AI, Common Voice, Shrutilipi) with the MUCS code-switched data and a Hindi and English replay slice is the path; the result would ship as a second model file behind a language setting.
- **Auth** in front of the app, so it can live beyond a tailnet.
- **Cardputer over Bluetooth**: a low-energy control channel so the phone can switch the device's Wi-Fi on only for a transfer, and find it without mDNS.
- **Ask Turnwise from the Cardputer's keyboard**, with the answer on its screen, through the waker's proxy.
- **The Cardputer's bookmarks as markers** in the transcript.

## Licences

Code is MIT, the Android and iPhone apps included. The models have their own terms: pyannote community-1 is CC-BY-4.0 and gated; Qwen3-ASR is Apache-2.0; DeepFilterNet is MIT/Apache-2.0; the MMS forced aligner weights, used only by the unwired window mode, are CC-BY-NC-4.0. Check the Qwen4 model card for its own terms. The Baloo 2 font bundled in `static/fonts/` is under the SIL Open Font License.

## Tests

```bash
.venv/bin/python -I tests/test_chat.py   # index, retrieval, prompt budget, validation, sessions, race on clear/delete
.venv/bin/python -I tests/test_dictate.py   # dictation pieces join into whole sentences
.venv/bin/python pipeline.py             # self-checks for chunking, alignment, context-echo stripping, LLM batch retries
(cd android && ./gradlew :shared:testDebugUnitTest)   # dictation clean-up and pieces, formatting, shared by both apps
(cd android && ./gradlew testFullDebugUnitTest)   # note parsing, loudness blocks, markdown, speaker colours against the web app; Hinglish transliteration; loop collapsing
python3 docs/diagrams/build.py           # redraws the diagrams, checking every connector
```

GitHub runs the same checks on every pull request ([`.github/workflows/checks.yml`](.github/workflows/checks.yml)), without a GPU: the chat tests and pipeline self-checks, the diagrams, both Android flavours with their tests, the demo server's types, and a scan of the whole history for secrets. The iPhone app is built on the Mac for now.

The phone behaviour (chat, player, instant navigation, drafts surviving re-renders) is checked in WebKit with Playwright's iPhone profile; the scripts live outside the repo for now.

