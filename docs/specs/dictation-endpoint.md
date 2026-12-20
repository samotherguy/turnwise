# Dictation endpoint (`POST /api/dictate`)

The Turnwise keyboard, on iPhone and Android, turns short bursts of speech into finished text and types it into whatever app is open. The aim is text you would have typed yourself: no "um"s, self-corrections applied, punctuation in place, lists where you listed things, and Hindi and English mixed freely.

By default the phone does the work. It uses the phone's own recogniser and, on iPhones that have it, Apple's on-device language model for the clean-up. Older phones get a simpler rule-based clean-up. When the person sets "Transcribe on: Turnwise AI" in Settings, the app sends each burst here first and falls back to the phone if the server doesn't answer in time. The server is the better choice for Hinglish and for the full clean-up.

The server implements it in [`dictate.py`](../../dictate.py), and the demo server in [`demo/src/dictation.ts`](../../demo/src/dictation.ts). If the server is away or slow, the phone does the work.

## Request

`POST /api/dictate`, `multipart/form-data`, same authentication as the other `/api/*` routes.

| Field    | What it holds |
|----------|---------------|
| `file`   | The recording: WAV, 16 kHz, mono, 16-bit. Usually 2 to 30 seconds. |
| `lang`   | The language picked for the phone's recogniser: `en-IN` or `hi-IN`. A hint only. |
| `style`  | `clean` (default: the speaker's own wording, tidied), `formal` (polished, professional) or `casual` (chat-like). |
| `field`  | Where the text goes, guessed from the text field: `message`, `text`, `search`, `email address` or `web address`. |
| `before` | Optional. Up to 400 characters already in the field before the cursor. Use it to continue the sentence and match its tone. Never repeat it in the answer. |
| `words`  | Optional. The person's own names and terms, one per line, spelt as they should appear. |

## Response

`200` with JSON:

```json
{ "text": "Can we meet tomorrow at 5 to go over the contract?", "raw": "um can we meet tomorrow at four no wait five to go over the uh contract", "ms": 840 }
```

- `text`: what gets typed. Required.
- `raw`: the transcript before clean-up. Optional, for debugging.
- `ms`: server time spent. Optional.

Anything other than a 200 with a `text` string counts as a failure and the phone takes over. The phone then runs its own light pass over `text` (spelling of `words`, and a capital or lower-case first letter to fit `before`), so the server need not worry about those two.

## Two steps on the server

1. **Speech to text** with the same model the pipeline uses for meetings, so Hinglish comes out as well as it does in notes.
2. **Clean-up** with the local language model the chat already uses. The app's own prompt for Apple's model is a good starting point: the clean-up prompt in `android/shared/src/commonMain/kotlin/com/rollingrecorder/DictationCleanup.kt`, which both apps use. In short:
   - Keep every point the speaker made, in their order and words.
   - Remove fillers, false starts and repeats.
   - Apply self-corrections ("at four, no wait, five" becomes "at 5"; "scratch that" drops what came before it).
   - Add punctuation and capitals, and write numbers and times as digits.
   - Make a list only for three or more separate points or steps.
   - Keep Hindi in Latin letters and never translate.
   - Never add greetings, sign-offs or comments, and never answer a question that was dictated.
   - Follow `style`. For `search`, `email address` and `web address` fields, no sentence punctuation.
   - If the answer drops much of what was said, return the plain transcript instead. Small models sometimes answer the text or cut its start.

## What the app expects

- **Speed.** The app waits 8 seconds plus half a second per second of speech, at most 30, then gives up and uses the phone. Both steps together should take 2 to 3 seconds for a 10-second burst. A dictation request should not queue behind a meeting being processed.
- **Warm models.** The pipeline unloads the speech model when idle and takes about 20 seconds to load it again, which is longer than the app waits. While dictation is in use, both models need to stay loaded, or this route needs small models of its own kept loaded.
- **Hinglish in Latin script.** Hindi words come back written in English letters ("kal meeting hai"), not Devanagari, the same as the meeting transcripts.
- **Nothing kept.** Dictation is not a note. Don't save the audio, the text, `before` or `words`, and don't list any of it in the notes.

## Warming up

`POST /api/dictate/warm` is sent when a dictation session starts, so the models are loaded by the first word. It answers at once.

## In pieces, while you talk

A long dictation would otherwise wait until ✓ for all its work: about 20 s for a 35 s email draft, most of it the clean-up writing the text out again. So the phone also sends it in pieces, cut at pauses, and the server works on each while the person keeps talking.

- `POST /api/dictate/piece`: `session` (a random id the phone makes), `index` (0, 1, 2, …), `file`, and the same `lang`, `style`, `field`, `before` and `words` as above. Answers `{"ok": true}` at once. Each piece is transcribed, then cleaned up as the continuation of the pieces before it. A pause is not always the end of a sentence, so the last sentence of each cleaned piece is held back, without its full stop, and cleaned again with the next piece; only sentences whose end the model has seen are kept as they are. A held-back sentence over 400 characters is kept anyway, so the wait after ✓ stays short.
- `POST /api/dictate/finish`: `session`, `index` (the last piece's), `file` (the audio after the last cut, possibly empty). Waits for every piece and answers like `/api/dictate`, plus `pieces`.

Finish answers `409` when a piece went missing, the GPU was busy, or the server restarted mid-dictation. The phone then sends the whole recording to `/api/dictate`, and after that falls back to its own text. Sessions live in memory only and go after ten minutes. A dictation too short to be cut simply uses `/api/dictate`.
