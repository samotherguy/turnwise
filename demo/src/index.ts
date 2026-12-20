// Turnwise demo server: the parts of the Turnwise API the phone apps use, for app store reviewers and new users.
// Notes are made up (src/notes.ts) and read-only. Dictation, Ask and uploads run on Workers AI within the free
// allowance (src/budget.ts). What a visitor makes (their chats and uploaded notes) is kept per device for 7 days.

import { NOTES, DemoNote, summaryOf, fullOf, markdown, label } from "./notes"
import { Budget, OverBudget, sttCost, llmCost, tokens, RATES } from "./budget"
import { SYSTEM, request, plausible, latinise } from "./dictation"
import { PAGES } from "./pages"

export interface Env { AI: Ai; DB: D1Database; ASSETS: Fetcher; STT_MODEL: string; LLM_MODEL: string; DAY_BUDGET: string; DEVICE_BUDGET: string }

const KEEP_DAYS = 7
const MAX_UPLOAD_BYTES = 6 * 1024 * 1024, MAX_UPLOAD_SECONDS = 5 * 60, MAX_DICTATION_SECONDS = 120

class HttpError extends Error { constructor(public status: number, msg: string) { super(msg) } }
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json", "access-control-allow-origin": "*" } })
const fail = (status: number, detail: string) => json({ detail }, status)

export default {
  async fetch(req: Request, env: Env): Promise<Response> {
    try {
      return await route(req, env)
    } catch (e) {
      if (e instanceof OverBudget) return fail(429, e.message)
      if (e instanceof HttpError) return fail(e.status, e.message)
      console.error(e)
      return fail(500, "The demo server hit a problem. Try again in a moment.")
    }
  },
  async scheduled(_: ScheduledController, env: Env) {
    const cutoff = Date.now() - KEEP_DAYS * 86400_000
    await env.DB.batch([
      env.DB.prepare("DELETE FROM notes WHERE created < ?").bind(cutoff),
      env.DB.prepare("DELETE FROM chats WHERE updated < ?").bind(cutoff),
      env.DB.prepare("DELETE FROM usage WHERE day < ?").bind(new Date(Date.now() - 3 * 86400_000).toISOString().slice(0, 10)),
    ])
  },
}

async function route(req: Request, env: Env): Promise<Response> {
  const url = new URL(req.url), path = url.pathname.replace(/\/+$/, "") || "/", m = req.method
  if (PAGES[path] && m === "GET") return new Response(PAGES[path], { headers: { "content-type": "text/html; charset=utf-8" } })
  if (!path.startsWith("/api/")) throw new HttpError(404, "Not found")

  // The apps send a random id made at install; without one, the address stands in.
  const ip = req.headers.get("cf-connecting-ip") ?? "unknown"
  const device = (req.headers.get("x-turnwise-device") ?? "").replace(/[^A-Za-z0-9-]/g, "").slice(0, 64) || "ip-" + ip
  const budget = new Budget(env.DB, device, ip, { day: Number(env.DAY_BUDGET), device: Number(env.DEVICE_BUDGET) })
  const c = { req, env, url, device, budget }
  const p = path.slice(4).split("/").map(decodeURIComponent) // "/api/notes/x" → ["", "notes", "x"]

  // "/notes/x/md" → "/notes/:md"; fixed paths (dictate/...) keep their names.
  const key = p[1] === "dictate" ? path.slice(4) : `/${p[1]}${p.length > 2 ? "/:" : ""}${p.slice(3).join("/")}`
  switch (`${m} ${key}`) {
    case "GET /me": return json({ login: "demo", name: "Demo", owner: false, demo: true })
    case "GET /settings": return json({ match_threshold: 0.55, denoise: true, atten_db: 30, language: "auto", theme: "system", login: "demo", name: "Demo", owner: false, demo: true, asr_backend: "demo", llm: "demo" })
    case "PUT /settings": return json({ ...(await req.json<object>().catch(() => ({}))), login: "demo", owner: false, demo: true })
    case "GET /speakers": return json({})
    case "DELETE /speakers/:": return json({ ok: true })
    case "GET /folders": return json(countFolders(await allNotes(c)))
    case "GET /notes": return json((await allNotes(c)).map(summaryOf))
    case "GET /search": return json(search(await allNotes(c), url.searchParams.get("q") ?? ""))
    case "GET /notes/:": return json(fullOf(await findNote(c, p[2])))
    case "GET /notes/:md": return new Response(markdown(await findNote(c, p[2])), { headers: { "content-type": "text/markdown; charset=utf-8" } })
    case "GET /notes/:audio": {
      // Only the example notes have audio (voiced on a Mac); recordings people upload are not kept.
      if (!NOTES.some(n => n.id === p[2])) throw new HttpError(404, "The demo keeps no audio of your recordings")
      // The iPhone player asks for byte ranges and won't play an answer that ignores them.
      const all = new Uint8Array(await (await env.ASSETS.fetch(new Request(`${url.origin}/audio/${p[2]}.m4a`))).arrayBuffer())
      const head = { "content-type": "audio/mp4", "accept-ranges": "bytes", "cache-control": "public, max-age=86400" }
      const r = /^bytes=(\d*)-(\d*)$/.exec(req.headers.get("range") ?? "")
      if (!r || (!r[1] && !r[2])) return new Response(all, { headers: head })
      const start = r[1] ? Number(r[1]) : Math.max(0, all.length - Number(r[2])), end = r[1] && r[2] ? Math.min(Number(r[2]), all.length - 1) : all.length - 1
      if (start > end || start >= all.length) return new Response(null, { status: 416, headers: { "content-range": `bytes */${all.length}` } })
      return new Response(all.subarray(start, end + 1), { status: 206, headers: { ...head, "content-range": `bytes ${start}-${end}/${all.length}` } })
    }
    case "PATCH /notes/:": return json(fullOf(await patchNote(c, p[2], await req.json())))
    case "DELETE /notes/:": await ownNote(c, p[2]); await env.DB.prepare("DELETE FROM notes WHERE id = ? AND device = ?").bind(p[2], device).run(); return json({ ok: true })
    case "POST /notes/:retranscribe": throw new HttpError(403, "Not available in the demo")
    case "POST /upload": return json(await upload(c))
    case "POST /dictate": return json(await dictate(c))
    case "POST /dictate/warm": return json({ asr: true, llm: true })
    // Pieces need state across requests; the phones send the recording whole when this is refused.
    case "POST /dictate/piece": case "POST /dictate/finish": throw new HttpError(404, "send it whole")
    case "GET /chats": return json((await chats(c)).filter(s => !url.searchParams.get("note") || s.note === url.searchParams.get("note")).map(chatSummary))
    case "POST /chats": return json(await newChat(c, await req.json<any>().catch(() => ({}))))
    case "GET /chats/:": return json(await chat(c, p[2]))
    case "POST /chats/:ask": return json(await ask(c, p[2], await req.json<any>()))
    case "POST /chats/:clear": { const s = await chat(c, p[2]); s.messages = []; await saveChat(c, s); return json({ ok: true }) }
    case "DELETE /chats/:": await env.DB.prepare("DELETE FROM chats WHERE id = ? AND device = ?").bind(p[2], device).run(); return json({ ok: true })
  }
  throw new HttpError(404, "Not found")
}

type Ctx = { req: Request; env: Env; url: URL; device: string; budget: Budget }

// ---------- notes ----------

async function ownNotes(c: Ctx): Promise<DemoNote[]> {
  const r = await c.env.DB.prepare("SELECT body FROM notes WHERE device = ? ORDER BY created DESC LIMIT 50").bind(c.device).all<{ body: string }>()
  return r.results.map(x => JSON.parse(x.body))
}
const allNotes = async (c: Ctx) => [...await ownNotes(c), ...NOTES]

async function findNote(c: Ctx, id: string) {
  const n = (await allNotes(c)).find(n => n.id === id)
  if (!n) throw new HttpError(404, "No such note")
  return n
}

async function ownNote(c: Ctx, id: string) {
  if (NOTES.some(n => n.id === id)) throw new HttpError(403, "The example notes can't be changed in the demo")
  const n = (await ownNotes(c)).find(n => n.id === id)
  if (!n) throw new HttpError(404, "No such note")
  return n
}

async function patchNote(c: Ctx, id: string, body: any) {
  const n = await ownNote(c, id)
  if (typeof body.title === "string" && body.title.trim()) n.title = body.title.trim().slice(0, 120)
  if (typeof body.folder === "string") n.folder = body.folder.trim().slice(0, 60)
  if (body.speakers && typeof body.speakers === "object")
    for (const [k, v] of Object.entries(body.speakers)) if (k in n.speakers) n.speakers[k] = typeof v === "string" && v.trim() ? v.trim().slice(0, 40) : null
  await c.env.DB.prepare("UPDATE notes SET body = ? WHERE id = ? AND device = ?").bind(JSON.stringify(n), id, c.device).run()
  return n
}

function countFolders(notes: DemoNote[]) {
  const out: Record<string, number> = {}
  for (const n of notes) out[n.folder] = (out[n.folder] ?? 0) + 1
  return out
}

const words = (s: string) => new Set((s.toLowerCase().match(/[\p{L}\p{N}]{3,}/gu) ?? []))

function search(notes: DemoNote[], q: string) {
  const want = [...words(q)]
  if (!want.length) return []
  return notes.flatMap(n => {
    const hit = n.segments.find(s => want.some(w => `${s.text} ${s.english ?? ""}`.toLowerCase().includes(w)))
    const inMeta = want.some(w => `${n.title} ${n.summary}`.toLowerCase().includes(w))
    return hit || inMeta ? [{ ...summaryOf(n), snippet: hit ? (hit.english ?? hit.text) : n.summary.slice(0, 140) }] : []
  })
}

// ---------- speech ----------

function base64(bytes: Uint8Array) {
  let s = ""
  for (let i = 0; i < bytes.length; i += 0x8000) s += String.fromCharCode(...bytes.subarray(i, i + 0x8000))
  return btoa(s)
}

/** Seconds of audio: exact for WAV, a generous guess (64 kbit/s) for compressed formats. */
function seconds(bytes: Uint8Array) {
  const isWav = bytes.length > 44 && String.fromCharCode(...bytes.subarray(0, 4)) === "RIFF"
  if (isWav) {
    const v = new DataView(bytes.buffer, bytes.byteOffset), rate = v.getUint32(28, true)
    return rate ? (bytes.length - 44) / rate : bytes.length / 32000
  }
  return bytes.length / 8000
}

async function transcribe(c: Ctx, audio: Uint8Array, opts: { language?: string; prompt?: string; maxSeconds: number }) {
  const secs = seconds(audio)
  if (secs > opts.maxSeconds) throw new HttpError(413, `The demo takes up to ${Math.round(opts.maxSeconds / 60)} minutes of audio at a time`)
  await c.budget.check(sttCost(secs))
  const out: any = await c.env.AI.run(c.env.STT_MODEL as any, {
    audio: base64(audio), ...(opts.language ? { language: opts.language } : {}), ...(opts.prompt ? { initial_prompt: opts.prompt } : {}), vad_filter: true,
  })
  await c.budget.charge(sttCost(out?.transcription_info?.duration ?? secs))
  // Whisper writes Hindi in Devanagari; Turnwise shows Hinglish in Latin letters, as people type it.
  return { text: latinise(String(out?.text ?? "").trim()), segments: ((out?.segments ?? []) as { start: number; end: number; text: string }[]).map(s => ({ ...s, text: latinise(s.text) })), duration: out?.transcription_info?.duration ?? secs }
}

async function llm(c: Ctx, system: string, user: string, maxOut: number) {
  const cost = llmCost(system + user, maxOut)
  await c.budget.check(cost)
  const out: any = await c.env.AI.run(c.env.LLM_MODEL as any, { messages: [{ role: "system", content: system }, { role: "user", content: user }], max_tokens: maxOut, temperature: 0.2 })
  // JSON-looking answers come back already parsed.
  const r = out?.response
  const text = (typeof r === "string" ? r : r == null ? "" : JSON.stringify(r)).trim()
  const used = out?.usage ? out.usage.prompt_tokens * RATES.llmIn + out.usage.completion_tokens * RATES.llmOut : llmCost(system + user, tokens(text))
  await c.budget.charge(used)
  return text
}

async function dictate(c: Ctx) {
  const t0 = Date.now()
  const form = await c.req.formData()
  const file = form.get("file") as unknown as File | null
  if (!file || typeof file === "string") throw new HttpError(400, "No audio")
  const str = (k: string, d = "") => String(form.get(k) ?? d)
  const lang = str("lang", "en-IN"), style = str("style", "clean"), field = str("field", "text"), before = str("before")
  const vocab = str("words").split("\n").map(w => w.trim()).filter(Boolean).slice(0, 50)
  const heard = await transcribe(c, new Uint8Array(await file.arrayBuffer()), {
    // English for en-IN; Hinglish is left to detection with a romanised hint, as Whisper has no Hinglish.
    language: lang.startsWith("en") ? "en" : undefined,
    prompt: [lang.startsWith("hi") ? "Haan toh basically hum log yeh baat kar rahe hain." : "", vocab.length ? "Names and terms: " + vocab.join(", ") + "." : ""].filter(Boolean).join(" "),
    maxSeconds: MAX_DICTATION_SECONDS,
  })
  const raw = heard.text
  if (!raw) return { text: "", raw: "", cleaned: false, ms: Date.now() - t0 }
  const t1 = Date.now()
  let text = raw
  try {
    const reply = await llm(c, SYSTEM, request(raw, style, field, before, vocab), Math.min(800, tokens(raw) * 2 + 60))
    const cleaned = (() => { try { return String(JSON.parse(reply.match(/\{[\s\S]*\}/)?.[0] ?? "").text ?? "") } catch { return reply } })().trim()
    if (cleaned && plausible(cleaned, raw)) text = cleaned
    else console.log("clean-up refused", JSON.stringify({ reply: reply.slice(0, 300) }))
  } catch (e) {
    if (e instanceof OverBudget) throw e // the speech was already paid for; say so rather than typing it raw
    console.error("clean-up failed", e)
  }
  return { text, raw, cleaned: text !== raw, ms: Date.now() - t0, asr_ms: t1 - t0, llm_ms: Date.now() - t1 }
}

async function upload(c: Ctx) {
  const body = new Uint8Array(await c.req.arrayBuffer())
  if (body.length > MAX_UPLOAD_BYTES) throw new HttpError(413, "The demo takes recordings up to 5 minutes")
  if ((await ownNotes(c)).length >= 20) throw new HttpError(429, "The demo keeps up to 20 of your recordings; delete one to add another")
  const q = c.url.searchParams
  const heard = await transcribe(c, body, { maxSeconds: MAX_UPLOAD_SECONDS })
  const segs = (heard.segments.length ? heard.segments : [{ start: 0, end: heard.duration, text: heard.text }]).filter(s => s.text.trim())
  let summary = "", actions: { owner: string | null; item: string }[] = [], title = q.get("title")?.trim() || ""
  if (heard.text) {
    const reply = await llm(c, `You summarise a voice recording for a notes app. Reply with JSON only: {"title": a title of at most 6 words, "summary": 2-4 plain sentences, "actions": [things someone said they or others will do, each a short imperative sentence]}. Use only what was said.`,
      `<transcript>${heard.text.slice(0, 12000)}</transcript>`, 400).catch(e => { if (e instanceof OverBudget) return ""; throw e })
    try {
      const o = JSON.parse(reply.match(/\{[\s\S]*\}/)?.[0] ?? "{}")
      summary = String(o.summary ?? ""); title ||= String(o.title ?? "")
      actions = (Array.isArray(o.actions) ? o.actions : []).slice(0, 10).map((a: unknown) => ({ owner: null, item: String(a) }))
    } catch { summary = reply.slice(0, 600) }
  }
  const created = Number(q.get("created")) > 1e9 ? new Date(Number(q.get("created")) * 1000) : new Date()
  const n: DemoNote = {
    id: "up-" + crypto.randomUUID().slice(0, 13), title: (title || q.get("filename") || "Recording").slice(0, 120),
    created: localIso(created), folder: (q.get("folder") ?? "").trim().slice(0, 60), duration: heard.duration,
    speakers: { SPEAKER_00: null }, summary: summary || "The demo couldn't write a summary for this one.",
    segments: segs.map(s => ({ start: s.start, end: s.end, speaker: "SPEAKER_00", text: s.text.trim(), hinglish: null, english: null })),
    action_items: actions,
  }
  await c.env.DB.prepare("INSERT INTO notes (id, device, created, body) VALUES (?, ?, ?, ?)").bind(n.id, c.device, Date.now(), JSON.stringify(n)).run()
  return { id: n.id }
}

/** Notes carry naive local time; the demo uses Singapore/India-ish +05:30 so dates look right for its audience. */
const localIso = (d: Date) => new Date(d.getTime() + 5.5 * 3600_000).toISOString().slice(0, 19)

// ---------- chat ----------

interface Msg { role: string; text: string; pending: boolean; detail: string; error: string | null; model: string; ts: number; sources: any[] }
interface Session { id: string; title: string; note: string | null; model: string; messages: Msg[]; updated: number }

async function chats(c: Ctx): Promise<Session[]> {
  const r = await c.env.DB.prepare("SELECT body FROM chats WHERE device = ? ORDER BY updated DESC LIMIT 50").bind(c.device).all<{ body: string }>()
  return r.results.map(x => JSON.parse(x.body))
}
const chatSummary = (s: Session) => ({ id: s.id, title: s.title, note: s.note, model: s.model, updated: s.updated, count: s.messages.length })

async function chat(c: Ctx, id: string) {
  const r = await c.env.DB.prepare("SELECT body FROM chats WHERE id = ? AND device = ?").bind(id, c.device).first<{ body: string }>()
  if (!r) throw new HttpError(404, "No such chat")
  return { ...JSON.parse(r.body), count: undefined } as Session
}

async function saveChat(c: Ctx, s: Session) {
  s.updated = Date.now() / 1000
  await c.env.DB.prepare("INSERT INTO chats (id, device, updated, body) VALUES (?, ?, ?, ?) ON CONFLICT (id) DO UPDATE SET updated = excluded.updated, body = excluded.body")
    .bind(s.id, c.device, Date.now(), JSON.stringify(s)).run()
}

async function newChat(c: Ctx, body: { note?: string; model?: string }) {
  if (body.model === "claude") throw new HttpError(403, "Claude is only available on your own Turnwise server")
  const note = body.note ? (await findNote(c, body.note)) : null
  if ((await chats(c)).length >= 30) throw new HttpError(429, "The demo keeps up to 30 chats; delete one to start another")
  const s: Session = { id: "chat-" + crypto.randomUUID().slice(0, 13), title: note ? note.title : "New chat", note: note?.id ?? null, model: "local", messages: [], updated: Date.now() / 1000 }
  await saveChat(c, s)
  return s
}

async function ask(c: Ctx, id: string, body: { text?: string; model?: string }) {
  const q = (body.text ?? "").trim().slice(0, 1000)
  if (!q) throw new HttpError(400, "empty question")
  if (body.model === "claude") throw new HttpError(403, "Claude is only available on your own Turnwise server")
  const s = await chat(c, id)
  const notes = s.note ? [await findNote(c, s.note)] : await allNotes(c)
  // The demo has a handful of notes: pass the summaries of all, and the lines that share the most words with the question.
  const want = words(q)
  const scored = notes.flatMap(n => n.segments.map((seg, turn) => ({ n, seg, turn, score: [...words(`${seg.text} ${seg.english ?? ""}`)].filter(w => want.has(w)).length })))
  const top = scored.filter(x => x.score > 0 || s.note).sort((a, b) => b.score - a.score).slice(0, s.note ? 60 : 12)
  const who = (n: DemoNote, k: string) => n.speakers[k] ?? label(k)
  const context = [
    ...notes.map(n => `Note "${n.title}" (${n.created.slice(0, 10)}): ${n.summary}`),
    "Lines:", ...top.map(x => `[${x.n.title}] ${who(x.n, x.seg.speaker)}: ${x.seg.english ?? x.seg.text}`),
  ].join("\n")
  const history = s.messages.slice(-6).map(m => `${m.role === "user" ? "Q" : "A"}: ${m.text}`).join("\n")
  const now = Date.now() / 1000
  s.messages.push({ role: "user", text: q, pending: false, detail: "", error: null, model: "local", ts: now, sources: [] })
  if (s.title === "New chat") s.title = q.slice(0, 60)
  let answer = "", error: string | null = null
  try {
    answer = await llm(c, "You answer questions about the user's recorded conversations, using only the notes given. Be brief and plain. If the notes don't say, say so. Hindi words may appear in Latin letters.",
      `${context}\n\n${history ? history + "\n" : ""}Q: ${q}`, 350)
  } catch (e) {
    if (!(e instanceof OverBudget)) throw e
    error = e.message
  }
  s.messages.push({
    role: "assistant", text: answer, pending: false, detail: "", error, model: "local", ts: Date.now() / 1000,
    sources: top.slice(0, 3).filter(x => x.score > 0).map(x => ({ note: x.n.id, title: x.n.title, created: x.n.created, turn: x.turn, start: x.seg.start, speaker: who(x.n, x.seg.speaker), hinglish: x.seg.hinglish ?? x.seg.text, english: x.seg.english ?? x.seg.text })),
  })
  await saveChat(c, s)
  return s
}
