# Dictation endpoint (`POST /api/dictate`)

The iPhone's Turnwise keyboard turns short bursts of speech into text and types it into whatever app is open. By default it transcribes on the phone with Apple's speech model. When the person sets "Transcribe on: Server" in Settings, the app sends each burst to this endpoint first and falls back to the phone if the server doesn't answer in time. The server is the better choice for mixed Hindi and English.

The app already calls this route. Until the server has it, every request fails and the phone does the work.

## Request

`POST /api/dictate`, `multipart/form-data`, same authentication as the other `/api/*` routes.

| Field  | What it holds |
|--------|---------------|
| `file` | The recording: WAV, 16 kHz, mono, 16-bit. Usually 2 to 30 seconds. |
| `lang` | The language the person picked for the phone model: `en-IN` or `hi-IN`. A hint only; the server can ignore it. |

## Response

`200` with JSON:

```json
{ "text": "Can we meet tomorrow at four?", "raw": "um can we meet tomorrow at four", "ms": 840 }
```

- `text`: what gets typed. Required.
- `raw`: the transcript before clean-up. Optional, for debugging.
- `ms`: server time spent. Optional.

Anything other than a 200 with a `text` string counts as a failure and the phone takes over.

## What the app expects

- **Speed.** The app waits 6 seconds, then gives up and uses the phone. A dictation request should not queue behind a meeting being processed.
- **A warm model.** The pipeline unloads the speech model when idle and takes about 20 seconds to load it again, which is longer than the app waits. While dictation is in use the model needs to stay loaded, or there should be a small separate model kept loaded for this route.
- **Light clean-up only.** Drop fillers (um, uh, hmm), fix punctuation and capitals. Do not rewrite or summarise.
- **Hinglish in Latin script.** Hindi words come back written in English letters ("kal meeting hai"), not Devanagari, the same as the meeting transcripts.
- **Nothing kept.** Dictation is not a note. Don't save the audio or the text, and don't list it anywhere in the notes.
