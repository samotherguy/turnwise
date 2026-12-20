package com.rollingrecorder

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DictationPiecesTest {
    /** Speech at 1000, with pauses (at 10) at the given seconds, [secs] long. */
    private fun talk(secs: Double, vararg pauses: Double): FloatArray {
        val f = FloatArray((secs * 20).toInt()) { 1000f }
        for (p in pauses) for (i in (p * 20).toInt() until (p * 20).toInt() + 8) if (i < f.size) f[i] = 10f
        return f
    }

    @Test fun shortWaits() = assertNull(DictationPieces.cut(talk(8.0, 5.0), 0))
    @Test fun noPauseYetWaits() = assertNull(DictationPieces.cut(talk(14.0), 0))
    @Test fun cutsInAPause() {
        val c = DictationPieces.cut(talk(13.0, 3.0, 12.0), 0)!!
        assertEquals(true, c in 241..247, "cut at frame $c")   // inside the pause at 12 s, not the one at 3 s
    }
    @Test fun ignoresAPauseBeforeTenSeconds() = assertNull(DictationPieces.cut(talk(11.0, 5.0), 0))
    @Test fun forcesAtTwentyFive() {
        val c = DictationPieces.cut(talk(25.0), 0)
        assertEquals(true, c != null && c > 20 * 22)
    }
    @Test fun countsFromTheLastCut() = assertNull(DictationPieces.cut(talk(19.0, 12.0, 18.0), 12 * 20 + 3))

    @Test fun framesMeasureLoudness() {
        val pcm = ByteArray(DictationPieces.FRAME_BYTES * 2)
        for (i in DictationPieces.FRAME_BYTES until pcm.size step 2) { pcm[i] = 0xE8.toByte(); pcm[i + 1] = 0x03 } // 1000
        val f = DictationPieces.frames(pcm, 0, pcm.size)
        assertEquals(0f, f[0]); assertEquals(1000f, f[1])
    }
}
