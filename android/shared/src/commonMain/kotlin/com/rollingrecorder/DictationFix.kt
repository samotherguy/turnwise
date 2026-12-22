package com.rollingrecorder

/**
 * The keyboard's Fix button, shared by both phones (docs/specs/dictation-endpoint.md, "Fixing what it typed").
 *
 * Fix works on what is in the box now, your own edits included, not on a memory of what the keyboard typed:
 * the Turnwise keyboard has no letter keys, so editing by hand means switching keyboards and back. The whole box
 * is fixed when it is short, the paragraph you are in when it is long ([FixRegion]). [FixMemory] keeps what the
 * keyboard typed only to learn from the words you changed by hand, and the text from before a fix for Undo fix.
 * A suggested [Lesson] is kept only when you tap Save, so one bad fix never changes later dictations.
 */
object FixRegion {
    /** The longest text one Fix covers; longer boxes are fixed a paragraph at a time. */
    const val MAX = 3000

    /** -> how many characters before and after the cursor Fix covers, given the text there. */
    fun pick(before: String, after: String): Pair<Int, Int> {
        if (before.length + after.length <= MAX) return before.length to after.length
        val start = before.lastIndexOf('\n').let { if (it < 0) 0 else it + 1 }
        val end = after.indexOf('\n').let { if (it < 0) after.length else it }
        val b = minOf(before.length - start, MAX / 2)
        return b to minOf(end, MAX - b)
    }

    /** [fixed] with the spaces and line breaks [original] had at either end, so it fits back where it was. */
    fun fit(original: String, fixed: String): String {
        val lead = original.takeWhile { it.isWhitespace() }
        val trail = original.takeLastWhile { it.isWhitespace() }
        return lead + fixed.trim() + if (original.isBlank()) "" else trail
    }
}

class FixMemory {
    /** What the keyboard last typed or fixed, as it should read, to compare with the box when you come back. */
    var typed: String = ""
        private set
    private var lastAt = 0L
    /** The text from before the last fix, and what the fix typed, for Undo fix. */
    var undo: Pair<String, String>? = null

    /** After typing [text]; [boxBefore] is what was before the cursor, to tell whether this continues it. */
    fun add(text: String, boxBefore: String, now: Long) {
        typed = if (typed.isNotEmpty() && now - lastAt < IDLE_MS && boxBefore.endsWith(typed)) typed + text else text
        lastAt = now
        undo = null
    }

    /** After a fix (or after learning from your edits): this is how the text reads now. */
    fun settled(text: String, now: Long) { typed = text; lastAt = now }

    fun clear() { typed = ""; undo = null }

    /** What to learn from: what it typed, if the box no longer has it word for word. Null when there is nothing. */
    fun edited(box: String, now: Long): String? =
        typed.trim().takeIf { it.isNotEmpty() && now - lastAt < IDLE_MS && box.isNotBlank() && !box.contains(it) }

    companion object {
        const val IDLE_MS = 30 * 60 * 1000L
    }
}

/** Something the Fix suggested remembering. kind "word": [word] heard as [heard]; kind "rule": [rule]. */
data class Lesson(val kind: String, val heard: String = "", val word: String = "", val everywhere: Boolean = false, val rule: String = "") {
    /** The line it adds to your settings: a word list line ("heard -> word" only when that is safe everywhere), or a rule. */
    val line: String get() = when {
        kind == "rule" -> rule
        everywhere && heard.isNotBlank() -> "$heard -> $word"
        else -> word
    }

    /** The keyboard's button for it. */
    val label: String get() = when {
        kind == "rule" -> "Save rule: $rule"
        everywhere && heard.isNotBlank() -> "Save: $heard → $word"
        else -> "Save word: $word"
    }

    /** Adds it to [prefs], unless it is already there. */
    fun save(prefs: DictationPrefs) {
        if (kind == "rule") {
            if (prefs.rules.none { it.equals(rule, ignoreCase = true) }) prefs.rulesText = (prefs.rules + rule).joinToString("\n")
        } else if (prefs.words.none { it.equals(line, ignoreCase = true) }) {
            prefs.wordsText = (prefs.words + line).joinToString("\n")
        }
    }
}
