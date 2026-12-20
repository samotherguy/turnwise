// The demo's web pages, including the privacy policy and support page the app stores link to.

const page = (title: string, body: string) => `<!doctype html><html lang="en"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>${title}</title>
<style>body{font:16px/1.6 -apple-system,system-ui,sans-serif;max-width:42rem;margin:3rem auto;padding:0 1.2rem;color:#222}
h1{font-size:1.6rem}h2{font-size:1.15rem;margin-top:2rem}a{color:#3378f5}li{margin:.3rem 0}small{color:#777}
nav a{margin-right:1rem}@media(prefers-color-scheme:dark){body{background:#111;color:#ddd}small{color:#999}}</style></head>
<body><nav><a href="/">Turnwise</a><a href="/privacy">Privacy</a><a href="/support">Support</a></nav>${body}</body></html>`

const ISSUES = "https://github.com/samotherguy/turnwise/issues"

export const PAGES: Record<string, string> = {
  "/": page("Turnwise", `<h1>Turnwise</h1>
<p>Turnwise transcribes conversations in Hindi, English and the mix of both: who spoke, turn by turn, with a summary,
action items and a chat over your recordings. It also has a dictation keyboard that tidies what you say into clean text.</p>
<p>Turnwise is made to work with a Turnwise server you run yourself. Until you connect one, the app uses this public
demo server, which has a few made-up meetings to look through and lets you try dictation, Ask and short recordings.</p>`),

  "/privacy": page("Turnwise privacy policy", `<h1>Privacy policy</h1>
<p><small>Last updated 20 December 2026</small></p>
<p>Turnwise has no accounts, no advertising, no analytics and no tracking. It does not sell or share your data. This page
explains exactly what leaves your phone, where it goes, and how long it is kept.</p>

<h2>Where your data goes</h2>
<p>Turnwise sends your recordings, dictation and questions to one server: the address set in the app's Settings.</p>
<ul>
<li><b>Your own Turnwise server.</b> If you set the address of a server you run, everything goes only there. The
developer of Turnwise has no access to it and receives nothing.</li>
<li><b>The demo server.</b> Until you set your own, the app uses a public demo server run by the developer on
Cloudflare. What it does with your data is described below.</li>
</ul>

<h2>What the app sends</h2>
<ul>
<li><b>Recordings</b> you choose to send or upload, with their title, folder and date.</li>
<li><b>Dictation</b> from the Turnwise keyboard: the audio of what you said, and to tidy it into the right form, up to
400 characters of the text already in the box before the cursor, the kind of box (for example a search or email
field) and your list of words to spell correctly. The keyboard does not record or send anything you type.</li>
<li><b>Questions</b> you ask in Ask.</li>
</ul>
<p>When the keyboard is set to transcribe on the phone, or the server can't be reached, dictation is handled by your
phone's own speech recognition and nothing is sent.</p>

<h2>Listening</h2>
<p>If you turn on listening, Turnwise keeps the last few hours of audio on your phone only, deleting the oldest as new
audio comes in. Nothing is sent unless you choose to save a part of it as a recording. Nothing is recorded during
phone calls, and listening only runs after you have started it yourself.</p>

<h2>The demo server</h2>
<ul>
<li>Speech is transcribed and text is tidied, summarised and answered by Cloudflare Workers AI. Cloudflare processes it
to give the answer and, under its terms, does not use it to train models.</li>
<li><b>Dictation</b> is not stored: the audio and text are discarded once the answer is sent.</li>
<li><b>Recordings you upload</b> are transcribed; the audio is discarded and the transcript and summary are kept for
7 days so you can look at them, then deleted. You can delete them sooner in the app.</li>
<li><b>Chats</b> in Ask are kept for 7 days, then deleted. You can delete them sooner in the app.</li>
<li>The app makes a random ID for your phone, not linked to your name, account or any other app. The demo keeps your
recordings and chats under it, so only your phone sees them.</li>
<li>To keep the free demo fair, it counts how much each phone ID and each internet address uses each day. These counts
are deleted after 3 days. Cloudflare also keeps short-lived request logs for running the service.</li>
</ul>

<h2>Permissions</h2>
<ul>
<li><b>Microphone</b>: to record meetings and dictation.</li>
<li><b>Keyboard full access</b>: iPhone keyboards need it to reach the network and the Turnwise app, which does the
recording. It is not used to read what you type. Android keyboards need only the microphone.</li>
<li><b>Speech recognition</b>: for transcribing on the phone.</li>
</ul>

<h2>Children</h2>
<p>Turnwise is not directed at children and does not knowingly collect data from them.</p>

<h2>Changes and contact</h2>
<p>Changes to this policy will be posted on this page with a new date. Questions or requests:
<a href="${ISSUES}">open an issue on GitHub</a>.</p>`),

  "/support": page("Turnwise support", `<h1>Support</h1>
<h2>Getting started</h2>
<ul>
<li>The app opens on a demo server with a few made-up meetings, so you can look around straight away.</li>
<li>To use your own recordings, run a Turnwise server and enter its address in <b>Settings</b>. The server's code and
set-up guide are in the <a href="https://github.com/samotherguy/turnwise">Turnwise repository</a>.</li>
<li>To use the dictation keyboard on iPhone: Settings, General, Keyboard, Keyboards, Add New Keyboard, Turnwise, then
turn on Allow Full Access. In any app, switch to it with the globe key and tap <b>Tap to talk</b>.</li>
<li>On Android: turn on Turnwise in your phone's keyboard settings, then pick it from the keyboard button in any text box.</li>
</ul>
<h2>Common questions</h2>
<ul>
<li><b>"Demo limit reached"</b>: the free demo allows a set amount of use per day, reset at midnight UTC. Your own
server has no such limit.</li>
<li><b>The keyboard opens Turnwise</b>: iPhone keyboards can't use the microphone themselves, so the keyboard asks the
Turnwise app to listen. It does this once, then you talk from the keyboard.</li>
</ul>
<h2>Contact</h2>
<p>Report a problem or ask a question by <a href="${ISSUES}">opening an issue on GitHub</a>.</p>`),
}
