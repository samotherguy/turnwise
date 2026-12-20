package com.rollingrecorder

/**
 * The keyboard's Fix button, shared by both phones (docs/specs/dictation-endpoint.md, "Fixing what it typed").
 *
 * [FixMemory] keeps what the keyboard typed into the box it is in since that box was empty: several dictations
 * (talk, ✓, talk, ✓) make one message, and feedback is about all of it. The server corrects the message and may
 * suggest [Lesson]s; a lesson is kept only when you tap Save, so one bad fix never changes later dictations.
 */
class FixMemory {
    private val parts = ArrayList<String>()
    private var lastAt = 0L

    /** Everything it typed, as typed (with any space it put in front). */
    val typed: String get() = parts.joinToString("")
    /** The message to correct. */
    val message: String get() = typed.trim()
    val pieces: Int get() = parts.size

    /** After typing [text] into a box whose text before the cursor was [before]. */
    fun add(text: String, before: String, now: Long) {
        // A new message if the box was emptied (sent), you typed or moved elsewhere, or it has been a while.
        if (parts.isNotEmpty() && (now - lastAt > IDLE_MS || !before.endsWith(typed))) parts.clear()
        parts += text
        lastAt = now
    }

    /** After the Fix swapped [text] in for what it typed. */
    fun replaced(text: String, now: Long) { parts.clear(); parts += text; lastAt = now }

    fun clear() { parts.clear() }

    /** After Undo took the last dictation back out. */
    fun dropLast() { if (parts.isNotEmpty()) parts.removeAt(parts.size - 1) }

    /** Whether there is a message to fix now. */
    fun usable(now: Long): Boolean = parts.isNotEmpty() && now - lastAt < IDLE_MS

    /** Whether what it typed is still all there, right before the cursor, so it can be swapped out safely. */
    fun intact(before: String): Boolean = parts.isNotEmpty() && before.endsWith(typed)

    /** The text to type in place of [typed]: the fixed message, with the same space in front. */
    fun replacement(fixed: String): String = typed.takeWhile { it == ' ' || it == '\n' } + fixed.trim()

    companion object {
        const val IDLE_MS = 10 * 60 * 1000L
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
