import Foundation

/// What the keyboard knows about where the text is going, sent to the app with each dictation.
struct DictationContext: Codable {
    /// Up to a few hundred characters before the cursor, so the text can continue a sentence or match its tone.
    var before = ""
    /// "message", "email address", "web address", "search" or "text", guessed from the field's keyboard settings.
    var field = "text"
}

/// The clean-up that needs no language model: it always runs, after the server or the on-device model too,
/// so your words are spelt your way whichever path the text took.
enum DictationCleanup {
    static let styles = ["clean", "formal", "casual"]

    static func rules(_ raw: String, context: DictationContext, words: [String]) -> String {
        var t = raw
        // Fillers the recogniser writes out.
        t = t.replacingOccurrences(of: #"(?i)\b(um+|uh+|erm+|hmm+|uhm+)\b[,.]?\s*"#, with: "", options: .regularExpression)
        // Stutters: "I I think" → "I think".
        t = t.replacingOccurrences(of: #"(?i)\b(\w+)(\s+\1\b)+"#, with: "$1", options: .regularExpression)
        // Spoken commands.
        t = t.replacingOccurrences(of: #"(?i)[,.]?\s*\bnew paragraph\b[,.]?\s*"#, with: "\n\n", options: .regularExpression)
        t = t.replacingOccurrences(of: #"(?i)[,.]?\s*\bnew line\b[,.]?\s*"#, with: "\n", options: .regularExpression)
        t = scratchThat(t)
        t = spell(t, words: words)
        // Tidy spacing around punctuation.
        t = t.replacingOccurrences(of: #"[ \t]+([,.?!;:])"#, with: "$1", options: .regularExpression)
        t = t.replacingOccurrences(of: #"[ \t]{2,}"#, with: " ", options: .regularExpression)
        t = t.replacingOccurrences(of: #"[ \t]*\n[ \t]*"#, with: "\n", options: .regularExpression)
        t = t.trimmingCharacters(in: .whitespaces)
        return fit(t, context: context)
    }

    /// "…, scratch that" drops the sentence or clause said just before it.
    private static func scratchThat(_ text: String) -> String {
        var t = text
        while let r = t.range(of: #"(?i)\bscratch that\b[,.]?"#, options: .regularExpression) {
            let head = String(t[..<r.lowerBound]).trimmingCharacters(in: CharacterSet(charactersIn: " ,"))
            let cut = head.dropLast().lastIndex(where: { ".?!\n".contains($0) }).map { head.index(after: $0) } ?? head.startIndex
            t = String(head[..<cut]) + " " + t[r.upperBound...].trimmingCharacters(in: .whitespaces)
        }
        return t
    }

    /// A word list line "wrong -> right" (or "wrong → right") is a fix; anything else is a word to spell your way.
    private static let arrow = #"\s*(->|→|=>)\s*"#

    private static func halves(_ line: String) -> [String] {
        guard let r = line.range(of: arrow, options: .regularExpression) else { return [line] }
        return [String(line[..<r.lowerBound]), String(line[r.upperBound...])]
    }

    /// The words to spell your way, without the fixes' wrong halves: what a language model should be told.
    static func targets(_ words: [String]) -> [String] {
        words.map { halves($0).last!.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
    }

    /// Your words, spelt and capitalised your way, also when the recogniser split them ("turn wise" → "Turnwise"),
    /// and your fixes: "kubernetties -> Kubernetes" replaces the first with the second wherever it is heard.
    /// Same rules as the shared Kotlin copy (android/shared/.../DictationCleanup.kt).
    static func spell(_ text: String, words: [String]) -> String {
        var t = text
        for line in words {
            let h = halves(line).map { $0.trimmingCharacters(in: .whitespaces) }
            if h.count == 2, !h[0].isEmpty, !h[1].isEmpty {
                let pattern = "(?i)(?<![\\w])" + NSRegularExpression.escapedPattern(for: h[0]) + "(?![\\w])"
                t = t.replacingOccurrences(of: pattern, with: NSRegularExpression.escapedTemplate(for: h[1]), options: .regularExpression)
            }
        }
        for w in targets(words) where w.count > 1 {
            let letters = w.filter { !$0.isWhitespace }
            let loose = letters.map { NSRegularExpression.escapedPattern(for: String($0)) }.joined(separator: #"[\s-]?"#)
            let pattern = "(?i)(?<![\\w])" + (letters.count >= 5 ? loose : NSRegularExpression.escapedPattern(for: w)) + "(?![\\w])"
            t = t.replacingOccurrences(of: pattern, with: NSRegularExpression.escapedTemplate(for: w), options: .regularExpression)
        }
        return t
    }

    /// Fits the text to where it lands: carries on a sentence in lower case, starts a new one in capitals,
    /// and leaves searches and addresses without a full stop.
    private static func fit(_ text: String, context: DictationContext) -> String {
        guard var t = Optional(text), !t.isEmpty else { return text }
        let before = context.before.trimmingCharacters(in: .whitespaces)
        let newSentence = before.isEmpty || ".?!\n".contains(before.last!)
        if ["search", "web address", "email address"].contains(context.field) {
            while let last = t.last, ".".contains(last) { t.removeLast() }
            return t
        }
        if newSentence {
            t = t.prefix(1).uppercased() + t.dropFirst()
        } else if common.contains(String(t.split(separator: " ").first ?? "").trimmingCharacters(in: .punctuationCharacters)) {
            // Carrying on a sentence: lower an ordinary first word, but keep "I" and names as they are.
            t = t.prefix(1).lowercased() + t.dropFirst()
        }
        // Capitals after each sentence end.
        t = t.replacingOccurrences(of: #"([.?!]\s+|\n)([a-z])"#, with: "$1\u{0}$2", options: .regularExpression)
        var out = ""
        var upNext = false
        for ch in t {
            if ch == "\u{0}" { upNext = true; continue }
            out += upNext ? ch.uppercased() : String(ch)
            upNext = false
        }
        return out
    }

    /// Ordinary words that start a dictation; only these are lowered when it carries on a sentence.
    private static let common: Set<String> = ["The", "A", "An", "And", "But", "So", "Then", "Also", "We", "You", "It", "This", "That", "Can", "Let", "Hey", "Ok", "Okay", "Yes", "No", "Please", "Thanks", "What", "When", "Where", "How", "Why", "If", "Is", "Are", "Do", "Did", "Will", "Just", "Maybe"]
    /// A language model's answer is used only if it kept most of what was said; a small model sometimes
    /// drops the start of a sentence or answers it instead.
    static func plausible(_ cleaned: String, raw: String) -> Bool {
        func words(_ s: String) -> Set<String> { Set(s.lowercased().split(whereSeparator: { !$0.isLetter }).map(String.init).filter { $0.count > 2 }) }
        let said = words(raw).subtracting(["um", "uh", "erm", "hmm", "like", "you", "know", "wait", "scratch", "that"])
        guard !said.isEmpty, !cleaned.isEmpty else { return false }
        let kept = Double(said.intersection(words(cleaned)).count) / Double(said.count)
        return kept >= 0.6 && cleaned.count < raw.count * 2 + 40
    }

    /// Instructions for a language model doing the full clean-up (the server uses the same rules; see
    /// docs/specs/dictation-endpoint.md).
    static func prompt(style: String, context: DictationContext, words: [String]) -> String {
        let tone = switch style {
        case "formal": "Style: formal. Use polished, professional wording, but keep the same meaning and the same person speaking."
        case "casual": "Style: casual, like a chat message. Lower-case is fine, no full stop needed at the end."
        default: "Style: clean. Keep the speaker's own tone and wording."
        }
        return """
        You are a dictation clean-up tool. You get a transcript of speech and return the same message as clean written text. \
        Keep every point the speaker made, in their order and their words, from the first word to the last. Only:
        - remove filler words (um, uh, so, like, you know), false starts and repeated words;
        - apply self-corrections: "at four, no wait, five" becomes "at five"; "scratch that" removes what came just before;
        - add punctuation and capitals, and write numbers and times as digits;
        - turn three or more separate steps or points into a list with one "- " line each. Never make a list of one line.
        Keep Hindi words in Latin letters, never Devanagari, and never translate. Never add greetings, sign-offs, quotes or comments, and never answer a question in the text.
        \(tone)

        Examples:
        Speech: um so can we meet tomorrow at four, no wait, five to go over the uh contract
        Text: Can we meet tomorrow at 5 to go over the contract?
        Speech: we need to buy milk eggs and bread
        Text: We need to buy milk, eggs and bread.
        Speech: so the plan is first we fix the login then we test it on the phone and then we ship it on friday
        Text: The plan:
        - Fix the login.
        - Test it on the phone.
        - Ship it on Friday.
        Speech: kal ki meeting cancel ho gayi hai so let's do it on monday
        Text: Kal ki meeting cancel ho gayi hai, so let's do it on Monday.

        The text goes into a \(context.field) field.\(targets(words).isEmpty ? "" : " If the speaker says any of these words, spell them exactly so; otherwise ignore them: \(targets(words).joined(separator: ", ")).")
        \(context.before.isEmpty ? "" : "The text continues after this, which you must not repeat: \"\(context.before.suffix(300))\"")
        """
    }
}
