#!/usr/bin/env python3
"""Folders and links for the notes, and an Obsidian vault built from them.
  vault.py autofolder [--apply]   propose a folder for every note that has none (one LLM call); --apply saves them in Turnwise
  vault.py related                have the LLM pick, from each meeting's nearest neighbours, the ones that really continue it (cached)
  vault.py export [dir]           write <dir>/Turnwise: one page per meeting, linked to its project, people and related meetings
Nothing is sent anywhere but the pipeline's own Ollama. The export only ever rewrites <dir>/Turnwise."""
import json, os, re, shutil, sys, urllib.request
from pathlib import Path
import numpy as np
import pipeline as pl

NOTE_ID = re.compile(r"^\d{4}-\d{2}-\d{2}-\d{6}-")
API = os.environ.get("AUDIO_NOTES_URL", "http://127.0.0.1:8470")
PROPOSAL = pl.NOTES / "autofolders.json"   # {note id: folder}, written by autofolder, read by export until applied
UNFILED = "Unfiled"
VAULT = Path(os.environ.get("VAULT_DIR", "~/notes/vault")).expanduser()
RELATED, MIN_SIM = 3, 0.35   # without LLM verdicts: links per meeting, and the cosine (after centring) below which two meetings are not "related"
VERDICTS = pl.NOTES / "related.json"   # {note id: {"seen": [candidate ids], "related": [ids]}}, written by `related`
SHORTLIST = 8

RELATED_PROMPT = """You decide which past meetings belong with a given meeting in someone's notes.
Input: THIS meeting, then numbered CANDIDATES, each as date | title | people | summary.
A candidate is related only if it is part of the same thread of work: an earlier or later session on the same deliverable, decision,
negotiation or problem, so that reading it would help someone understand THIS meeting. Sharing a client, a person or a general
subject is not enough. Return the numbers of the related candidates; an empty list is a fine answer."""
RELATED_SCHEMA = {"type": "object", "properties": {"related": {"type": "array", "items": {"type": "integer"}}}, "required": ["related"]}

FOLDER_PROMPT = """You file meeting notes into folders, one folder per client or project.
Input: the folders that already exist, then one line per note: n | date | title | people | summary.
Return JSON: folders (name + one line on what it holds) and notes (n + folder for EVERY note listed).
Rules: use an existing folder whenever the note belongs to it, spelled exactly as given. Create a new folder only for a client, project or
recurring topic that at least three notes share; name it in one to three words, the way the people in the meetings say it. A note that fits
nothing goes in "Misc". Never invent a folder for a single note."""
FOLDER_SCHEMA = {"type": "object", "properties": {
    "folders": {"type": "array", "items": {"type": "object", "properties": {"name": {"type": "string"}, "about": {"type": "string"}}, "required": ["name", "about"]}},
    "notes": {"type": "array", "items": {"type": "object", "properties": {"n": {"type": "integer"}, "folder": {"type": "string"}}, "required": ["n", "folder"]}}},
    "required": ["folders", "notes"]}


def notes():
    """-> [(id, meta, transcript)] for every finished note, oldest first."""
    out = []
    for d in sorted(pl.NOTES.iterdir()):
        t = pl.read_json(d / "transcript.json", None) if d.is_dir() and NOTE_ID.match(d.name) else None
        if t:
            out.append((d.name, pl.read_json(d / "meta.json", {}), t))
    return out


def canonical(names):
    """'acme' and 'ACME' are one folder: -> {lowercase: the spelling used most}."""
    count = {}
    for n in names:
        count[n] = count.get(n, 0) + 1
    best = {}
    for n in sorted(count, key=lambda n: -count[n]):
        best.setdefault(n.lower(), n)
    return best


def people(t):
    return [v for v in t.get("speakers", {}).values() if v]


def autofolder(args):
    ns = notes()
    canon = canonical([m["folder"] for _, m, _ in ns if m.get("folder")])
    todo = [(nid, t) for nid, m, t in ns if not m.get("folder")]
    if not todo:
        return print("every note already has a folder")
    # ponytail: one call holds ~250 notes inside NUM_CTX; past that, send them in slices and pass the folders found so far.
    lines = [f"{n} | {t.get('created', '')[:10]} | {t.get('title', '')} | {', '.join(people(t))} | {' '.join((t.get('summary') or '').split())[:220]}" for n, (_, t) in enumerate(todo)]
    out = pl.llm_json(FOLDER_PROMPT, "Existing folders: " + ", ".join(canon.values()) + "\n\n" + "\n".join(lines), FOLDER_SCHEMA)
    made = canonical([o["folder"].strip() for o in out["notes"] if o["folder"].strip()])
    spell = lambda f: canon.get(f.lower()) or made.get(f.lower()) or f
    got = {o["n"]: spell(o["folder"].strip()) for o in out["notes"] if 0 <= o["n"] < len(todo) and o["folder"].strip()}
    sizes = {}
    for f in got.values():
        sizes[f] = sizes.get(f, 0) + 1
    prop = {todo[n][0]: (f if sizes[f] >= 3 or f.lower() in canon else "Misc") for n, f in got.items()}   # the rule the prompt states, enforced
    pl.write_json(PROPOSAL, prop)
    about = {spell(f["name"].strip()): f["about"] for f in out["folders"]}
    tally = {}
    for f in prop.values():
        tally[f] = tally.get(f, 0) + 1
    for f, n in sorted(tally.items(), key=lambda x: -x[1]):
        print(f"{n:4}  {f}{'  (existing)' if f.lower() in canon else ''}  {about.get(f, '')}")
    print(f"{len(prop)} of {len(todo)} unfiled notes placed; saved to {PROPOSAL}")
    if "--apply" in args:
        prop.update({nid: canon[m["folder"].lower()] for nid, m, _ in ns if m.get("folder") and canon[m["folder"].lower()] != m["folder"]})   # 'ACME' joins 'acme'
        pl.write_json(pl.NOTES / "folders-before.json", {nid: m.get("folder", "") for nid, m, _ in ns if nid in prop})   # the way back
        for nid, f in prop.items():   # through the server, so transcript.json, meta.json and transcript.md stay in step
            req = urllib.request.Request(f"{API}/api/notes/{nid}", data=json.dumps({"folder": f}).encode(), method="PATCH", headers={"Content-Type": "application/json"})
            urllib.request.urlopen(req).read()
        print("applied to Turnwise")


def vectors(ns):
    """-> (ids, cosine matrix) from each note's mean chunk embedding, centred."""
    vec = {}
    for nid, _, _ in ns:
        p = pl.NOTES / nid / "chunks.npy"
        m = np.load(p).reshape(-1, 1024) if p.exists() else np.zeros((0, 1024))
        if len(m):
            vec[nid] = m.mean(0)
    ids = list(vec)
    if not ids:
        return ids, np.zeros((0, 0))
    centre = np.mean([vec[i] for i in ids], 0)   # every meeting shares a "this is a meeting" direction; with it left in, all of them look alike
    v = np.stack([vec[i] - centre for i in ids])
    v /= np.maximum(np.linalg.norm(v, axis=1, keepdims=True), 1e-9)
    return ids, v @ v.T


def card(t):
    return f"{t.get('created', '')[:10]} | {t.get('title', '')} | {', '.join(people(t))} | {' '.join((t.get('summary') or '').split())[:500]}"


def related(args):
    """Embeddings shortlist, the LLM decides. Only meetings whose shortlist changed are asked about again."""
    ns = notes(); by_id = {nid: t for nid, _, t in ns}
    ids, sims = vectors(ns)
    done = pl.read_json(VERDICTS, {})
    for k, nid in enumerate(ids):
        cand = [ids[j] for j in np.argsort(-sims[k]) if ids[j] != nid][:SHORTLIST]
        if done.get(nid, {}).get("seen") == cand:
            continue
        out = pl.llm_json(RELATED_PROMPT, "THIS: " + card(by_id[nid]) + "\n\nCANDIDATES:\n" + "\n".join(f"{n}. {card(by_id[c])}" for n, c in enumerate(cand)), RELATED_SCHEMA)
        done[nid] = {"seen": cand, "related": [cand[n] for n in dict.fromkeys(out["related"]) if 0 <= n < len(cand)]}
        pl.write_json(VERDICTS, done)
        print(f"{k + 1}/{len(ids)} {nid[:17]}: {len(done[nid]['related'])} of {len(cand)}", flush=True)
    print(f"{sum(len(v['related']) for v in done.values())} links over {len(done)} meetings -> {VERDICTS}")


PICK_PROMPT = """A new meeting note needs a folder. Input: the folders that exist, each with a few of its meetings, then the NEW note.
Return the one folder the new note belongs to, spelled exactly as given, or "none" if it does not clearly belong to any of them."""


def pick_folder(nd):
    """A finished note without a folder joins the existing folder it belongs to (one small LLM call). New folders come from `autofolder`."""
    meta, t = pl.read_json(nd / "meta.json", {}), pl.read_json(nd / "transcript.json", None)
    if meta.get("folder") or not t or not t.get("segments"):
        return
    groups = {}
    for nid, m, o in notes():
        if m.get("folder") and nid != nd.name:
            groups.setdefault(m["folder"], []).append(o.get("title", ""))
    groups.pop("Misc", None)
    if not groups:
        return
    listing = "\n".join(f"{f}: " + "; ".join(titles[-6:]) for f, titles in groups.items())
    out = pl.llm_json(PICK_PROMPT, f"FOLDERS\n{listing}\n\nNEW: {card(t)}", {"type": "object", "properties": {"folder": {"type": "string", "enum": list(groups) + ["none"]}}, "required": ["folder"]})
    if out["folder"] in groups:
        meta["folder"] = t["folder"] = out["folder"]
        pl.write_json(nd / "meta.json", meta); pl.write_json(nd / "transcript.json", t)


def after_run(nd):
    """Called by the server once a note is transcribed and indexed: file it, link it, refresh the vault. The owner's notes only."""
    if nd.parent != pl.NOTES:
        return
    pick_folder(nd)
    if VERDICTS.exists():
        related([])
    if (VAULT / "Turnwise").exists():
        export([str(VAULT)])


def safe(name):
    return " ".join(re.sub(r'[\\/:*?"<>|#^\[\]]+', " ", name).split()).rstrip(".")[:90] or "Untitled"


def export(args):
    vault = Path(args[0]).expanduser() if args else VAULT
    out = vault / "Turnwise"
    shutil.rmtree(out, ignore_errors=True)   # everything under Turnwise/ is generated; the rest of the vault is the user's
    ns, prop = notes(), pl.read_json(PROPOSAL, {})
    canon = canonical([m.get("folder") or prop.get(nid) or UNFILED for nid, m, _ in ns])
    folder = {nid: canon[(m.get("folder") or prop.get(nid) or UNFILED).lower()] for nid, m, _ in ns}
    page, used = {}, set()
    for nid, _, t in ns:
        name = safe(f"{t.get('created', nid)[:10]} {t.get('title') or nid}")
        while name.lower() in used:   # two meetings with one title on one day
            name += " " + nid[11:15]
        used.add(name.lower()); page[nid] = name
    ids, sims = vectors(ns)
    verdict = pl.read_json(VERDICTS, {})
    pairs = {}   # a link the LLM gave in either direction shows on both pages
    for a, v in verdict.items():
        for b in v["related"]:
            if a in page and b in page:
                pairs.setdefault(a, set()).add(b); pairs.setdefault(b, set()).add(a)
    by_folder, by_person, links = {}, {}, 0
    for nid, _, t in ns:
        if nid in verdict:
            rel = sorted(pairs.get(nid, ()), reverse=True)
        elif nid in ids:   # not judged yet: nearest neighbours stand in
            row = sims[ids.index(nid)]
            rel = [ids[j] for j in np.argsort(-row) if ids[j] != nid and row[j] >= MIN_SIM][:RELATED]
        else:
            rel = []
        who = people(t)
        md = (pl.NOTES / nid / "transcript.md").read_text() if (pl.NOTES / nid / "transcript.md").exists() else ""
        body = md.split("\n", 1)[1] if md.startswith("# ") else md
        head = ["---", f"date: {t.get('created', '')[:10]}", f"folder: {json.dumps(folder[nid])}", f"people: {json.dumps(who)}", f"turnwise: {nid}", "---", "",
                f"Project: [[{safe(folder[nid])}]]" + (" · People: " + ", ".join(f"[[{safe(w)}]]" for w in who) if who else ""), ""]
        if rel:
            head += ["Related: " + " · ".join(f"[[{page[r]}]]" for r in rel), ""]
        d = out / "Meetings" / safe(folder[nid])
        d.mkdir(parents=True, exist_ok=True)
        (d / (page[nid] + ".md")).write_text("\n".join(head) + body)
        by_folder.setdefault(folder[nid], []).append(nid); links += len(rel)
        for w in who:
            by_person.setdefault(w, []).append(nid)
    for kind, groups in (("Projects", by_folder), ("People", by_person)):
        (out / kind).mkdir(parents=True, exist_ok=True)
        for name, members in groups.items():
            (out / kind / (safe(name) + ".md")).write_text(f"# {name}\n\n" + "\n".join(f"- [[{page[n]}]]" for n in sorted(members, reverse=True)) + "\n")
    print(f"{len(ns)} meetings, {len(by_folder)} projects, {len(by_person)} people, {links} related links -> {out}")


if __name__ == "__main__":
    assert canonical(["acme", "ACME", "acme", "XY"]) == {"acme": "acme", "xy": "XY"} and safe('a/b: "c"?') == "a b c"
    cmds = {"autofolder": autofolder, "related": related, "export": export}
    if len(sys.argv) < 2 or sys.argv[1] not in cmds:
        sys.exit(__doc__)
    cmds[sys.argv[1]](sys.argv[2:])
