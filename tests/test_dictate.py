import re, sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))


def fake_clean(raw, style="clean", field="text", before="", words=()):
    """Like the language model: every answer is finished sentences, capital first, full stop last."""
    t = re.sub(r"\s+", " ", raw).strip()
    t = re.sub(r"(^|[.?!] )([a-z])", lambda m: m.group(1) + m.group(2).upper(), t)
    return t if not t or t[-1] in "?!" else t.rstrip(".") + "."


def run(pieces, clean=fake_clean):
    import dictate as dc
    dc.transcribe = lambda wav, lang, words=(): wav.decode()   # the "audio" is the words themselves
    dc.clean = clean
    sid = "test-" + str(len(pieces))
    for i, p in enumerate(pieces[:-1]):
        assert dc.piece(sid, i, p.encode())["ok"]
    return dc.finish(sid, len(pieces) - 1, pieces[-1].encode(), wait=5)


def test_pause_is_not_a_full_stop():
    out = run(["I can see the speech model is", "doing something and the other model is helping. so the more I use",
               "this keyboard the better it gets"])
    assert out["text"] == ("I can see the speech model is doing something and the other model is helping. "
                           "So the more I use this keyboard the better it gets."), out["text"]


def test_ended_sentences_are_kept_and_nothing_lost():
    out = run(["first point is done. and then", "the second one?", "yes the third", ""])
    words = lambda t: re.findall(r"[a-z]+", t.lower())
    assert words(out["text"]) == words("first point is done and then the second one yes the third"), out["text"]
    assert out["text"].startswith("First point is done. ") and "second one? Yes the third." in out["text"], out["text"]


def test_held_back_sentence_has_a_limit():
    import dictate as dc
    long = "word " * 100
    keep, tail = dc.hold_back(long.strip() + ".")
    assert tail == "" and keep.startswith("word")
    assert dc.hold_back("One. Two") == ("One.", "Two")
    assert dc.hold_back("- a\n- b") == ("- a", "- b")


def test_without_the_language_model_the_raw_words_still_join():
    out = run(["so we", "meet at five"], clean=lambda *a, **k: None)
    assert out["text"] == "so we meet at five", out["text"]


if __name__ == "__main__":
    for name, fn in list(globals().items()):
        if name.startswith("test_"):
            fn(); print("ok", name)
