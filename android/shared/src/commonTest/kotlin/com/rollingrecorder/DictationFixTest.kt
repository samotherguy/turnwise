package com.rollingrecorder

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DictationFixTest {
    private class Prefs : DictationPrefs {
        override var engine = "server"; override var language = "en-IN"; override var style = "clean"
        override var wordsText = ""; override var rulesText = ""; override var snippetsText = ""; override var historyText = ""
        override var sessionMinutes = 0; override val smartOnPhone = false
    }

    @Test fun severalDictationsMakeOneMessage() {
        val m = FixMemory()
        m.add("Can it support", "", 0)
        m.add(" up to 23 people?", "Can it support", 1000)
        assertEquals("Can it support up to 23 people?", m.message)
        assertTrue(m.intact("Hi. Can it support up to 23 people?"))
        assertEquals("Can it support up to 2 or 3 people?", m.replacement("Can it support up to 2 or 3 people?"))
    }

    @Test fun aNewMessageStartsAfterSendingEditingOrAWhile() {
        val m = FixMemory()
        m.add("First.", "", 0)
        m.add("Second.", "", 1000)                        // the box was emptied: sent
        assertEquals("Second.", m.message)
        m.add(" Third.", "Second. typed by hand", 2000)   // you typed in between
        assertEquals("Third.", m.message)
        m.add(" Fourth.", " Third.", 2000 + FixMemory.IDLE_MS + 1)
        assertEquals("Fourth.", m.message)
        assertFalse(m.usable(2000 + 2 * FixMemory.IDLE_MS + 2))
    }

    @Test fun keepsTheSpaceInFrontWhenSwapping() {
        val m = FixMemory()
        m.add(" said Gwen", "I", 0)
        assertEquals(" said Qwen", m.replacement("said Qwen"))
        assertFalse(m.intact("I said Gwen but edited"))
        m.dropLast(); assertEquals(0, m.pieces)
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
