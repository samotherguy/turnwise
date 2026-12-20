#!/usr/bin/env python3
"""Voices the made-up demo meetings with macOS's Indian English voices, so the app's player has something to play.

Run on a Mac from demo/: python3 scripts/make-audio.py
Writes public/audio/<note id>.m4a and src/audio-times.json (each line's start and end in the new audio),
which src/notes.ts uses in place of the hand-written times.
"""
import json, os, subprocess, sys, tempfile, wave

VOICES = {  # note id -> speaker -> voice
    "demo-launch-plan": {"SPEAKER_00": "Tara", "SPEAKER_01": "Aman", "SPEAKER_02": "Rishi"},
    "demo-design-review": {"SPEAKER_00": "Lekha", "SPEAKER_01": "Rishi"},
    "demo-family-trip": {"SPEAKER_00": "Aman", "SPEAKER_01": "Tara"},
    "demo-voice-memo": {"SPEAKER_00": "Rishi"},
}
GAP = 0.45  # seconds of quiet between turns
RATE = 16000

notes = json.loads(subprocess.check_output(
    ["node", "--experimental-strip-types", "--no-warnings", "-e",
     "import('./src/notes.ts').then(m => console.log(JSON.stringify(m.NOTES.map(n => ({id: n.id, segments: n.segments})))))"]))
times = {}
with tempfile.TemporaryDirectory() as tmp:
    for n in notes:
        pcm, spans, t = b"", [], 0.0
        for i, s in enumerate(n["segments"]):
            aiff, wav = f"{tmp}/{i}.aiff", f"{tmp}/{i}.wav"
            subprocess.run(["say", "-v", VOICES[n["id"]][s["speaker"]], "-o", aiff, s["text"]], check=True)
            subprocess.run(["afconvert", "-f", "WAVE", "-d", f"LEI16@{RATE}", "-c", "1", aiff, wav], check=True)
            with wave.open(wav) as w:
                clip = w.readframes(w.getnframes())
            pcm += clip
            end = t + len(clip) / 2 / RATE
            spans.append([round(t, 2), round(end, 2)])
            pcm += b"\0" * int(GAP * RATE) * 2
            t = end + GAP
        whole = f"{tmp}/{n['id']}.wav"
        with wave.open(whole, "wb") as w:
            w.setnchannels(1); w.setsampwidth(2); w.setframerate(RATE); w.writeframes(pcm)
        subprocess.run(["afconvert", "-f", "m4af", "-d", "aac", "-b", "48000", whole, f"public/audio/{n['id']}.m4a"], check=True)
        times[n["id"]] = spans
        print(n["id"], f"{t:.1f} s", os.path.getsize(f"public/audio/{n['id']}.m4a") // 1024, "KB")
json.dump(times, open("src/audio-times.json", "w"), indent=1)
