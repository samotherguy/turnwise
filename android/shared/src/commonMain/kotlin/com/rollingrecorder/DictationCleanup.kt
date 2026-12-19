package com.rollingrecorder

/** What the keyboard knows about where the text is going. */
data class DictationContext(
    /** Up to a few hundred characters before the cursor, so the text can continue a sentence. */
    val before: String = "",
    /** "message", "email address", "web address", "search" or "text", guessed from the field's settings. */
    val field: String = "text",
)

/**
 * The clean-up that needs no language model. It always runs, after the server too, so your words are spelt
 * your way whichever path the text took. Same rules as the iPhone keyboard (ios/Common/DictationCleanup.swift).
 */
object DictationCleanup {
    fun rules(raw: String, context: DictationContext, words: List<String>): String {
        var t = raw
        // Fillers the recogniser writes out.
        t = t.replace(Regex("""(?i)\b(um+|uh+|erm+|hmm+|uhm+)\b[,.]?\s*"""), "")
        // Stutters: "I I think" → "I think".
        t = t.replace(Regex("""(?i)\b(\w+)(\s+\1\b)+"""), "$1")
        // Spoken commands.
        t = t.replace(Regex("""(?i)[,.]?\s*\bnew paragraph\b[,.]?\s*"""), "\n\n")
        t = t.replace(Regex("""(?i)[,.]?\s*\bnew line\b[,.]?\s*"""), "\n")
        t = scratchThat(t)
        t = spell(t, words)
        // Tidy spacing around punctuation.
        t = t.replace(Regex("""[ \t]+([,.?!;:])"""), "$1")
        t = t.replace(Regex("""[ \t]{2,}"""), " ")
        t = t.replace(Regex("""[ \t]*\n[ \t]*"""), "\n")
        t = t.trim(' ', '\t')
        return fit(t, context)
    }

    /** "…, scratch that" drops the sentence or clause said just before it. */
    private fun scratchThat(text: String): String {
        var t = text
        val cmd = Regex("""(?i)\bscratch that\b[,.]?""")
        while (true) {
            val m = cmd.find(t) ?: break
            val head = t.substring(0, m.range.first).trim(' ', ',')
            val cut = head.dropLast(1).indexOfLast { it in ".?!\n" }.let { if (it < 0) 0 else it + 1 }
            t = head.substring(0, cut) + " " + t.substring(m.range.last + 1).trim(' ', '\t')
        }
        return t
    }

    /**
     * Snippets: lines "what you say = what gets typed". A dictation that is only the trigger becomes the text;
     * a trigger inside a longer dictation is replaced where it stands. Runs last, so nothing rewrites the text.
     */
    fun expand(text: String, snippets: String): String {
        val pairs = snippets.lines().mapNotNull { line ->
            val i = line.indexOf('=')
            if (i <= 0) null else line.substring(0, i).trim().takeIf { it.isNotEmpty() }?.let { it to line.substring(i + 1).trim() }
        }.filter { it.second.isNotEmpty() }
        if (pairs.isEmpty()) return text
        val bare = { s: String -> s.lowercase().replace(Regex("""[^\p{L}\p{N}]+"""), " ").trim() }
        pairs.firstOrNull { bare(it.first) == bare(text) }?.let { return it.second }
        var t = text
        for ((say, typed) in pairs) {
            val words = bare(say).split(" ").filter { it.isNotEmpty() }.joinToString("""[\s,.-]+""") { Regex.escape(it) }
            if (words.isEmpty()) continue
            // A full stop after it would stick to a link or an address; drop it ("?" and "!" stay).
            t = t.replace(Regex("""(?i)(?<![\p{L}\p{N}])""" + words + """(?![\p{L}\p{N}])\.?""")) { typed }
        }
        return t
    }

    /** A word list line "wrong -> right" (or "wrong → right") is a fix; anything else is a word to spell your way. */
    private val arrow = Regex("""\s*(->|→|=>)\s*""")

    /** The words to spell your way, without the fixes' wrong halves: what a language model should be told. */
    fun targets(words: List<String>): List<String> = words.map { it.split(arrow).last().trim() }.filter { it.isNotEmpty() }

    /** Your words, spelt and capitalised your way, also when the recogniser split them ("turn wise" → "Turnwise"),
     *  and your fixes: "kubernetties -> Kubernetes" replaces the first with the second wherever it is heard. */
    fun spell(text: String, words: List<String>): String {
        var t = text
        for (line in words) {
            val parts = line.split(arrow)
            if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
                val wrong = parts[0].trim()
                val right = parts[1].trim()
                t = t.replace(Regex("""(?i)(?<![\w])""" + Regex.escape(wrong) + """(?![\w])""")) { right }
            }
        }
        for (w in targets(words).filter { it.length > 1 }) {
            val letters = w.filter { !it.isWhitespace() }
            val loose = letters.map { Regex.escape(it.toString()) }.joinToString("""[\s-]?""")
            val pattern = """(?i)(?<![\w])""" + (if (letters.length >= 5) loose else Regex.escape(w)) + """(?![\w])"""
            t = t.replace(Regex(pattern)) { w }
        }
        return t
    }

    /** Carries on a sentence in lower case, starts a new one in capitals, and leaves searches without a full stop. */
    private fun fit(text: String, context: DictationContext): String {
        if (text.isEmpty()) return text
        var t = text
        val before = context.before.trim(' ', '\t')
        val newSentence = before.isEmpty() || before.last() in ".?!\n"
        if (context.field in setOf("search", "web address", "email address")) return t.trimEnd('.')
        if (newSentence) {
            t = t.take(1).uppercase() + t.drop(1)
        } else if (t.split(' ').first().trim { !it.isLetterOrDigit() } in common) {
            // Carrying on a sentence: lower an ordinary first word, but keep "I" and names as they are.
            t = t.take(1).lowercase() + t.drop(1)
        }
        // Capitals after each sentence end.
        return t.replace(Regex("""([.?!]\s+|\n)([a-z])""")) { it.groupValues[1] + it.groupValues[2].uppercase() }
    }

    /** Ordinary words that start a dictation; only these are lowered when it carries on a sentence. */
    private val common = setOf("The", "A", "An", "And", "But", "So", "Then", "Also", "We", "You", "It", "This", "That", "Can", "Let",
        "Hey", "Ok", "Okay", "Yes", "No", "Please", "Thanks", "What", "When", "Where", "How", "Why", "If", "Is", "Are", "Do", "Did",
        "Will", "Just", "Maybe")

    /** The field kind a keyboard can tell from the field's settings. */
    fun field(email: Boolean, url: Boolean, search: Boolean, send: Boolean): String = when {
        email -> "email address"
        url -> "web address"
        search -> "search"
        send -> "message"
        else -> "text"
    }
}
