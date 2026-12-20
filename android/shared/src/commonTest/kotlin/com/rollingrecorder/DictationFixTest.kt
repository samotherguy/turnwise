package com.rollingrecorder

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DictationFixTest {
    private class Prefs : DictationPrefs {
        override var engine = "server"; override var language = "en-IN"; override var style = "clean"
        override var wordsText = ""; override var rulesText = ""; override var snippetsText = ""; override var historyText = ""
        override var sessionMinutes = 0; override val smartOnPhone = false
    }

    @Test fun aShortBoxIsFixedWhole() {
        assertEquals(10 to 4, FixRegion.pick("Hello GY. ", "Bye."))
    }

    @Test fun aLongBoxIsFixedAParagraphAtATime() {
        val before = "x".repeat(4000) + "\nThe paragraph I am in, with GY"
        val after = " in it.\n" + "y".repeat(4000)
        val (b, a) = FixRegion.pick(before, after)
        assertEquals("The paragraph I am in, with GY in it.", before.takeLast(b) + after.take(a))
    }

    @Test fun theFixFitsBackWithItsSpaces() {
        assertEquals(" Fixed text.\n", FixRegion.fit(" fixd text\n", "Fixed text."))
        assertEquals("Fixed.", FixRegion.fit("fixd", "  Fixed.  "))
    }

    @Test fun learnsOnlyWhenYouChangedWhatItTyped() {
        val m = FixMemory()
        m.add("Ping Gwen", "", 0)
        m.add(" tomorrow.", "Ping Gwen", 1000)
        assertEquals("Ping Gwen tomorrow.", m.typed)
        assertNull(m.edited("Hi. Ping Gwen tomorrow.", 2000))          // still there word for word
        assertEquals("Ping Gwen tomorrow.", m.edited("Ping Qwen tomorrow.", 2000))
        m.settled("Ping Qwen tomorrow.", 3000)
        assertNull(m.edited("Ping Qwen tomorrow.", 4000))             // asked once, not again
        m.add("New.", "", 5000)                                         // a new message after sending
        assertEquals("New.", m.typed)
        assertNull(m.edited("Changed.", 5000 + FixMemory.IDLE_MS + 1))  // too long ago
    }

    @Test fun lessonsSaveOnceAndOnlySafeSwaps() {
        val p = Prefs().apply { wordsText = "Turnwise" }
        Lesson("word", heard = "AGI", word = "agy", everywhere = true).save(p)
        Lesson("word", heard = "take", word = "tick", everywhere = false).save(p)
        Lesson("word", heard = "take", word = "tick", everywhere = false).save(p)
        Lesson("rule", rule = "Keep 'basically'.").save(p)
        Lesson("rule", rule = "keep 'basically'.").save(p)
        assertEquals(listOf("Turnwise", "AGI -> agy", "tick"), p.words)
        assertEquals(listOf("Keep 'basically'."), p.rules)
        assertEquals("Save: AGI → agy", Lesson("word", "AGI", "agy", true).label)
        assertEquals("Save word: tick", Lesson("word", "take", "tick", false).label)
    }
}
