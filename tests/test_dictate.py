import re, sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))


def fake_clean(raw, style="clean", field="text", before="", words=(), rules=()):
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


def test_fix_keeps_only_sound_lessons():
    import dictate as dc
    dc.pl.llm_up = lambda t=1: True
    answer = {"text": "Ask agy and press the tick.", "lessons": [
        {"kind": "word", "heard": "AGI", "word": "agy", "everywhere": True, "rule": ""},
        {"kind": "word", "heard": "take", "word": "tick", "everywhere": False, "rule": ""},
        {"kind": "word", "heard": "Qwen", "word": "Qwen", "everywhere": True, "rule": ""},   # same word: no swap
        {"kind": "word", "heard": "limbs", "word": "LLMs", "everywhere": True, "rule": ""},  # a real word: no swap
        {"kind": "rule", "heard": "", "word": "", "everywhere": False, "rule": "Keep 'basically'."},
        {"kind": "rule", "heard": "", "word": "", "everywhere": False, "rule": "Old rule."},  # already saved
        {"kind": "rule", "heard": "", "word": "", "everywhere": False, "rule": " "}]}
    seen = {}
    def fake_llm(messages, schema, **k):
        seen["user"] = messages[1]["content"]
        return answer
    dc.pl.llm_messages = fake_llm
    out = dc.fix("Ask AGI and press the take.", "it's agy and tick", words=["Turnwise"], rules=["Old rule."])
    assert out["text"] == "Ask agy and press the tick." and out["feedback"] == "it's agy and tick"
    assert out["lessons"] == [{"kind": "word", "heard": "AGI", "word": "agy", "everywhere": True},
                              {"kind": "word", "heard": "take", "word": "tick", "everywhere": False},
                              {"kind": "word", "heard": "Qwen", "word": "Qwen", "everywhere": False},
                              {"kind": "word", "heard": "limbs", "word": "LLMs", "everywhere": False}], out["lessons"]
    assert "<message>Ask AGI and press the take.</message>" in seen["user"] and "- Old rule." in seen["user"]
    assert dc.fix("", "x") is None and dc.fix("text", "") is None
    answer["text"] = "x" * 999   # an answer far longer than the message is not a fix
    assert dc.fix("short", "fix it") is None


def test_rules_go_before_what_changes():
    import dictate as dc
    r = dc.request("hello", "clean", "message", "Hi", ["Qwen"], ["Keep 'gonna'."])
    assert r.index("Words:") < r.index("Rules:") < r.index("Style:") < r.index("Before:") < r.index("<transcript>")


def test_learn_picks_small_swaps_only():
    import dictate as dc
    assert dc.edits("I asked the GY about it.", "I asked agy about it.") == [("the GY", "agy")]
    assert dc.edits("Ping Gwen at 5.", "Ping Qwen at 5!") == [("Gwen", "Qwen")]
    assert dc.edits("See you at six.", "Totally different message here now.") == []
    assert dc.edits("Hello there.", "hello there") == []          # only case and punctuation
    dc.pl.llm_up = lambda t=1: True
    dc.pl.llm_messages = lambda m, schema, **k: {"lessons": [
        {"kind": "word", "heard": "Gwen", "word": "Qwen", "everywhere": True, "rule": ""},
        {"kind": "word", "heard": "invented", "word": "pair", "everywhere": True, "rule": ""}]}  # not one of the edits
    assert dc.learn("Ping Gwen at 5.", "Ping Qwen at 5.")["lessons"] == [{"kind": "word", "heard": "Gwen", "word": "Qwen", "everywhere": True}]


if __name__ == "__main__":
    for name, fn in list(globals().items()):
        if name.startswith("test_"):
            fn(); print("ok", name)
