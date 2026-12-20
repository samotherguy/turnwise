// The demo's own web pages. The privacy policy and support page that the app stores link to live in docs/site/
// (GitHub Pages); these are short pointers for anyone who opens the demo address in a browser.

const page = (title: string, body: string) => `<!doctype html><html lang="en"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>${title}</title>
<style>body{font:16px/1.55 -apple-system,system-ui,sans-serif;max-width:40rem;margin:3rem auto;padding:0 1.2rem;color:#222}
h1{font-size:1.5rem}a{color:#3378f5}@media(prefers-color-scheme:dark){body{background:#111;color:#ddd}}</style></head>
<body>${body}</body></html>`

export const PAGES: Record<string, string> = {
  "/": page("Turnwise demo server", `<h1>Turnwise demo server</h1>
<p>This is the public demo behind the Turnwise app. It has a few made-up meetings to look through, and lets you try
dictation, Ask and short recordings without a Turnwise server of your own.</p>
<p>Nothing you dictate is kept. Chats and recordings you make in the demo are kept for 7 days so you can come back to
them, then deleted. Audio is never stored. Use is limited each day to stay within a free allowance.</p>`),
}
