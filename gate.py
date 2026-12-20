#!/usr/bin/env python3
"""Which turns contain Hindi and need the LLM pass? English turns are copied as they are, which is most of the LLM's work gone.
Devanagari is found by a regex; Hindi typed in Latin letters ("Kya tha?", "Ab dono last week hi aayenge") by a small
character n-gram classifier trained on your own stored notes:
  gate.py train --before YYYY-MM-DD    # only notes from before the gate was switched on: afterwards skipped turns look English by construction
The model holds words from your meetings, so it lives beside the notes (HINDI_GATE), never in the repo. No file, or any error: every turn goes to the LLM."""
import difflib, os, pickle, re, sys
from pathlib import Path

NOTES = Path(os.environ.get("NOTES_DIR", "~/notes/audio")).expanduser()
PATH = Path(os.environ.get("HINDI_GATE", NOTES / "hindi_gate.pkl")).expanduser()
DEV = re.compile(r"[ऀ-ॿ]")
THRESHOLD = 0.16   # measured on 528 held-out turns: 99% of Hindi turns sent, 7% of English ones sent needlessly
_model = None


def hindi_turns(texts):
    """-> [bool] per text: True = send to the LLM."""
    global _model
    try:
        if _model is None:
            _model = pickle.loads(PATH.read_bytes()) if PATH.exists() else False
        if not _model:
            return [True] * len(texts)
        latin = [i for i, t in enumerate(texts) if not DEV.search(t)]
        out = [True] * len(texts)
        if latin:
            for i, p in zip(latin, _model["clf"].predict_proba([texts[i] for i in latin])[:, 1]):
                out[i] = bool(p >= _model["threshold"])
        return out
    except Exception:
        return [True] * len(texts)


def train(before):
    import json
    from sklearn.feature_extraction.text import TfidfVectorizer
    from sklearn.linear_model import LogisticRegression
    from sklearn.pipeline import make_pipeline, make_union
    sim = lambda x, y: difflib.SequenceMatcher(None, x.lower().split(), y.lower().split()).ratio()
    pos, neg = [], []
    for d in sorted(NOTES.iterdir()):
        if not re.match(r"^\d{4}-\d{2}-\d{2}-\d{6}-", d.name) or d.name[:10] >= before or not (d / "transcript.json").exists():
            continue
        for s in json.loads((d / "transcript.json").read_text()).get("segments", []):
            x, e = s.get("text", ""), s.get("english")
            if not x or e is None or len(x) > 1500 or DEV.search(x):
                continue
            if sim(x, e) < 0.6 and len(x.split()) >= 2:   # the LLM translated it: it had Hindi in it
                pos.append(x)
            elif sim(x, e) > 0.999:                        # the LLM copied it: it was English
                neg.append(x)
    clf = make_pipeline(make_union(TfidfVectorizer(analyzer="char_wb", ngram_range=(2, 5), sublinear_tf=True, min_df=2), TfidfVectorizer(analyzer="word", min_df=2)),
                        LogisticRegression(C=10, max_iter=2000, class_weight="balanced"))
    clf.fit(pos + neg, [1] * len(pos) + [0] * len(neg))
    PATH.write_bytes(pickle.dumps({"clf": clf, "threshold": THRESHOLD, "before": before, "rows": [len(pos), len(neg)]}))
    print(f"trained on {len(pos)} Hindi-in-Latin and {len(neg)} English turns from notes before {before} -> {PATH}")


if __name__ == "__main__":
    assert hindi_turns(["हाँ ठीक है"]) == [True]
    if len(sys.argv) == 4 and sys.argv[1:3] == ["train", "--before"]:
        train(sys.argv[3])
    else:
        sys.exit(__doc__)
