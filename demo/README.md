# Turnwise demo server

A small stand-in for the Turnwise server, on Cloudflare Workers, so people can try the phone apps without running their own. The store builds of the iPhone and Android apps open on it. It is not Turnwise: the real server runs on your own machine with a GPU (see the [main README](../README.md#setup)) and is far more accurate.

It answers the parts of the API the apps use:

- **Notes.** Four made-up meetings in [`src/notes.ts`](src/notes.ts), with audio in `public/audio/` made by [`scripts/make-audio.py`](scripts/make-audio.py). They are read-only.
- **Uploads.** A recording sent from the app is transcribed by Whisper on Workers AI and tidied by Gemma 4 (26B). There are no speakers and no Hinglish rewrite, which is the main gap from the real thing.
- **Ask.** Answers from the demo notes and your own uploads, with the turns it used.
- **Dictation.** The `/api/dictate` routes the keyboards call, Fix, spoken edits and learning from your edits included (pieces sent while you talk are not: the phones send the recording whole), as in [`docs/specs/dictation-endpoint.md`](../docs/specs/dictation-endpoint.md).
- **Pages.** `/privacy` and `/support`, linked from the store listings.

## What it keeps

Uploads and chats are stored in D1 for 7 days, keyed by a random ID the app makes for each phone, then deleted by a daily cron. Audio is transcribed and thrown away. Usage counts per phone and per IP address are kept for 3 days to enforce the limits.

## Staying on the free plan

Workers AI's free allowance is 10,000 neurons a day, and past it Workers AI refuses rather than bills. [`src/budget.ts`](src/budget.ts) stops well before that: 8,000 a day for everyone (`DAY_BUDGET`) and 600 a day for one phone (`DEVICE_BUDGET`), three phones' worth for one IP address. Over the limit, the app shows a plain message saying when it resets.

## Deploy your own

```bash
npm install
npx wrangler login
npx wrangler d1 create turnwise-demo     # put the database_id it prints in wrangler.jsonc
npm run db:init
npm run deploy
```

`npm run dev` runs it locally (`npm run db:init:local` first). If you deploy your own, change the demo address in `android/shared/src/commonMain/kotlin/com/rollingrecorder/Onboarding.kt` (`DEMO_SERVER`) in `ios/project.yml` and in `android/app/build.gradle.kts` (the `play` flavour), and the contact details in [`src/pages.ts`](src/pages.ts).
