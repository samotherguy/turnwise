// Keeps the demo inside the Workers AI free allowance (10,000 neurons a day, reset at 00:00 UTC).
// Costs are estimated from Cloudflare's published rates before each call, and charged after it, to the whole
// demo, to the device and to the IP address (a device id is easy to fake, an address less so).

// A neuron is $0.011 per 1,000, so $1 per million tokens is 90,909 neurons per million.
const LLM_RATES: Record<string, { llmIn: number; llmOut: number }> = {
  "@cf/google/gemma-4-26b-a4b-it": { llmIn: 9091 / 1e6, llmOut: 27273 / 1e6 },        // $0.10 / $0.30 per million
  "@cf/meta/llama-3.1-8b-instruct-fp8-fast": { llmIn: 4119 / 1e6, llmOut: 34868 / 1e6 },
}

export const RATES = { sttPerMinute: 46.63, ...LLM_RATES["@cf/google/gemma-4-26b-a4b-it"] } // whisper-large-v3-turbo

/** Call once per request with the configured model, so the estimates follow it. Unknown models are charged as the dearer of the two. */
export function useModel(model: string) {
  Object.assign(RATES, LLM_RATES[model] ?? { llmIn: 9091 / 1e6, llmOut: 34868 / 1e6 })
}

export const sttCost = (seconds: number) => RATES.sttPerMinute * Math.max(seconds, 1) / 60
export const tokens = (s: string) => Math.ceil(s.length / 3.5)
export const llmCost = (input: string, maxOut: number) => tokens(input) * RATES.llmIn + maxOut * RATES.llmOut

export class OverBudget extends Error {
  constructor(public who: "day" | "device") {
    super(who === "day"
      ? "The demo has used up today's free allowance. It resets at midnight UTC, or connect your own Turnwise server in Settings."
      : "You've reached today's demo limit on this phone. It resets at midnight UTC, or connect your own Turnwise server in Settings.")
  }
}

export interface Limits { day: number; device: number }

const today = () => new Date().toISOString().slice(0, 10)

export class Budget {
  constructor(private db: D1Database, private device: string, private ip: string, private limits: Limits) {}

  private keys() { return [["*", this.limits.day], ["d:" + this.device, this.limits.device], ["ip:" + this.ip, this.limits.device * 3]] as const }

  /** Throws OverBudget if spending [cost] now would cross any limit. */
  async check(cost: number) {
    const keys = this.keys()
    const rows = await this.db.prepare(`SELECT who, neurons FROM usage WHERE day = ? AND who IN (?, ?, ?)`)
      .bind(today(), ...keys.map(k => k[0])).all<{ who: string; neurons: number }>()
    const used = new Map(rows.results.map(r => [r.who, r.neurons]))
    for (const [who, limit] of keys) {
      if ((used.get(who) ?? 0) + cost > limit) throw new OverBudget(who === "*" ? "day" : "device")
    }
  }

  async charge(cost: number) {
    const stmt = this.db.prepare(`INSERT INTO usage (day, who, neurons) VALUES (?, ?, ?)
      ON CONFLICT (day, who) DO UPDATE SET neurons = neurons + excluded.neurons`)
    await this.db.batch(this.keys().map(([who]) => stmt.bind(today(), who, cost)))
  }
}
