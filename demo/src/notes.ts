// Made-up meetings for the demo. Every name, company and number here is invented.
// Their audio is made by scripts/make-audio.py, which also writes where each line starts in it.

import TIMES from "./audio-times.json" with { type: "json" }

type Seg = [start: number, end: number, speaker: string, hinglish: string, english?: string]

export interface DemoNote {
  id: string; title: string; created: string; folder: string; duration: number
  speakers: Record<string, string | null>; summary: string
  segments: { start: number; end: number; speaker: string; text: string; hinglish: string | null; english: string | null }[]
  action_items: { owner: string | null; item: string }[]
}

function note(id: string, title: string, created: string, folder: string, speakers: Record<string, string | null>,
              summary: string, segs: Seg[], actions: [string | null, string][]): DemoNote {
  const at = (TIMES as unknown as Record<string, [number, number][]>)[id]
  if (at) segs = segs.map((s, i) => [at[i][0], at[i][1], s[2], s[3], s[4]] as Seg)
  return {
    id, title, created, folder, duration: segs[segs.length - 1][1], speakers, summary,
    segments: segs.map(([start, end, speaker, hinglish, english]) => ({
      start, end, speaker, text: hinglish, hinglish, english: english ?? null,
    })),
    action_items: actions.map(([owner, item]) => ({ owner, item })),
  }
}

export const NOTES: DemoNote[] = [
  note("demo-launch-plan", "Café app launch plan", "2026-12-18T10:30:00", "Work",
    { SPEAKER_00: "Priya", SPEAKER_01: "Rohan", SPEAKER_02: null },
    "Priya and Rohan agreed to launch the ordering app for the two Bandra cafés on 15 January, a week later than planned, so the payment provider can finish its checks. Rohan will run a soft launch with staff from 8 January. The third speaker raised that the menu photos are out of date; new ones will be shot this week. Marketing spend stays at the agreed budget.",
    [
      [0, 6.5, "SPEAKER_00", "Okay, toh launch date pe baat karte hain. Payment wala abhi bhi pending hai na?", "Okay, let's talk about the launch date. The payment one is still pending, right?"],
      [6.5, 14, "SPEAKER_01", "Haan, unka verification thoda time le raha hai. They said five more working days."],
      [14, 21, "SPEAKER_00", "Then let's not push it. Fifteenth January rakhte hain, aur usse pehle ek soft launch.", "Then let's not push it. Let's keep the fifteenth of January, and a soft launch before that."],
      [21, 29, "SPEAKER_01", "I can do the soft launch from the eighth, sirf staff aur regulars ke saath.", "I can do the soft launch from the eighth, only with staff and regulars."],
      [29, 37, "SPEAKER_02", "Ek cheez, menu photos bahut purane hain. Half the items look different now.", "One thing, the menu photos are very old. Half the items look different now."],
      [37, 43, "SPEAKER_00", "Good point. Is hafte shoot kar lete hain. Budget same rahega.", "Good point. Let's shoot them this week. The budget stays the same."],
      [43, 48, "SPEAKER_01", "Done. Main photographer ko aaj hi message karta hoon.", "Done. I'll message the photographer today."],
    ],
    [["Rohan", "Run the staff soft launch from 8 January"], ["Rohan", "Book the photographer for new menu photos this week"], ["Priya", "Confirm the 15 January date with the payment provider"]]),

  note("demo-design-review", "Onboarding design review", "2026-12-16T15:00:00", "Work",
    { SPEAKER_00: "Meera", SPEAKER_01: "Sam" },
    "Meera walked Sam through the new sign-up screens. They cut the flow from five steps to three by moving the profile photo to later, and agreed every step should show a tick once it is done. Sam asked for a dark mode check before the build goes to testers on Friday.",
    [
      [0, 8, "SPEAKER_00", "So this is the new sign-up. Pehle paanch steps the, ab teen hain.", "So this is the new sign-up. Earlier there were five steps, now there are three."],
      [8, 15, "SPEAKER_01", "Nice. Where did the profile photo go?"],
      [15, 23, "SPEAKER_00", "Woh baad mein, first time you post something. Usse drop-off kam hoga.", "That comes later, the first time you post something. That should reduce drop-off."],
      [23, 31, "SPEAKER_01", "Makes sense. Can each step show a tick when it's actually done? Users like to see progress."],
      [31, 37, "SPEAKER_00", "Haan, I'll add that. Green tick, aur next button tabhi enable hoga.", "Yes, I'll add that. A green tick, and the next button only enables then."],
      [37, 44, "SPEAKER_01", "And please check dark mode before Friday, last time the text was invisible."],
    ],
    [["Meera", "Add a done tick to each sign-up step"], ["Meera", "Check every screen in dark mode before Friday's test build"]]),

  note("demo-family-trip", "Goa trip planning", "2026-12-14T20:15:00", "Personal",
    { SPEAKER_00: "Arjun", SPEAKER_01: "Neha" },
    "Arjun and Neha planned four nights in Goa from 27 December. They chose a stay in Assagao over the beach area to keep it quiet, will rent scooters there, and split the bookings: Arjun takes flights, Neha the villa.",
    [
      [0, 7, "SPEAKER_00", "Toh twenty-seventh se chaar raatein, theek hai?", "So four nights from the twenty-seventh, okay?"],
      [7, 14, "SPEAKER_01", "Haan. But beach ke paas nahi, bahut crowd hoga New Year pe.", "Yes. But not near the beach, it will be very crowded at New Year."],
      [14, 21, "SPEAKER_00", "Assagao mein ek villa dekha tha, quiet hai aur pool bhi hai.", "I saw a villa in Assagao, it's quiet and has a pool too."],
      [21, 27, "SPEAKER_01", "Perfect. Scooters wahin rent kar lenge.", "Perfect. We'll rent scooters there."],
      [27, 33, "SPEAKER_00", "Main flights book karta hoon, tu villa kar de.", "I'll book the flights, you book the villa."],
    ],
    [["Arjun", "Book flights for 27 December"], ["Neha", "Book the Assagao villa for four nights"]]),

  note("demo-voice-memo", "Ideas for the weekend", "2026-12-12T08:05:00", "",
    { SPEAKER_00: null },
    "A short voice memo: fix the balcony light, call the plumber about the kitchen tap, and try the new South Indian place on Sunday.",
    [
      [0, 6, "SPEAKER_00", "Weekend ke liye kuch cheezein. Balcony ki light fix karni hai.", "A few things for the weekend. The balcony light needs fixing."],
      [6, 11, "SPEAKER_00", "Plumber ko call karna hai, kitchen ka tap phir se leak ho raha hai.", "Need to call the plumber, the kitchen tap is leaking again."],
      [11, 16, "SPEAKER_00", "And Sunday ko woh naya South Indian place try karte hain.", "And on Sunday let's try that new South Indian place."],
    ],
    [[null, "Fix the balcony light"], [null, "Call the plumber about the kitchen tap"]]),
]

export function summaryOf(n: DemoNote) {
  return {
    id: n.id, title: n.title, created: n.created, folder: n.folder, duration: n.duration,
    status: { state: "done", detail: "", started: null },
    speakers: Object.entries(n.speakers).map(([k, v]) => v ?? label(k)), warning: null, summary: n.summary,
  }
}

export function fullOf(n: DemoNote) {
  return { ...summaryOf(n), speakers: n.speakers, segments: n.segments, action_items: n.action_items, backend: "demo" }
}

export const label = (k: string) => k.startsWith("SPEAKER_") ? `Speaker ${Number(k.slice(8)) + 1}` : k

export function markdown(n: DemoNote) {
  const name = (k: string) => n.speakers[k] ?? label(k)
  const t = (s: number) => `${Math.floor(s / 60)}:${String(Math.floor(s % 60)).padStart(2, "0")}`
  return [`# ${n.title}`, "", n.summary, "", "## Action items", ...n.action_items.map(a => `- ${a.owner ? a.owner + ": " : ""}${a.item}`),
    "", "## Transcript", ...n.segments.map(s => `**${name(s.speaker)}** (${t(s.start)}): ${s.text}`)].join("\n")
}
