package com.rollingrecorder

/**
 * Where to cut a long dictation into pieces while the person is still talking, so the server can transcribe and
 * tidy each one meanwhile (docs/specs/dictation-endpoint.md, "In pieces"). Both phones measure the loudness of
 * every 50 ms of sound and ask this every half second; the same rule then holds on both.
 *
 * A piece is at least 10 s long and ends in the middle of a pause: 300 ms quieter than a third of the piece's
 * average loudness, within the last 2 s. With no pause by 25 s, it ends at the quietest moment of the last 2 s.
 */
object DictationPieces {
    const val FRAME_MS = 50
    /** Bytes of 16 kHz mono 16-bit sound in one frame. */
    const val FRAME_BYTES = 16_000 * 2 * FRAME_MS / 1000
    private const val MIN = 10_000 / FRAME_MS
    private const val FORCE = 25_000 / FRAME_MS
    private const val QUIET = 300 / FRAME_MS
    private const val LOOK = 2_000 / FRAME_MS

    /**
     * [rms]: the loudness of each frame so far (any scale). [from]: the first frame not yet sent.
     * -> the frame to cut before (the next piece starts there), or null to keep listening.
     */
    fun cut(rms: FloatArray, from: Int): Int? {
        val end = rms.size
        if (end - from < MIN) return null
        var sum = 0.0
        for (i in from until end) sum += rms[i]
        val mean = sum / (end - from)
        var best = -1
        var bestLevel = Double.MAX_VALUE
        // Newest first, so the piece is as long as it can be; never so early that the piece is under 10 s.
        for (i in end - QUIET downTo maxOf(from + MIN - QUIET, end - LOOK)) {
            var l = 0.0
            for (j in i until i + QUIET) l += rms[j]
            l /= QUIET
            if (l < mean / 3) return i + QUIET / 2
            if (l < bestLevel) { bestLevel = l; best = i }
        }
        return if (end - from >= FORCE && best >= 0) best + QUIET / 2 else null
    }

    /** The loudness of each whole frame of 16 kHz mono 16-bit sound in [pcm], from byte [start] to [end]. */
    fun frames(pcm: ByteArray, start: Int, end: Int): FloatArray {
        val n = (end - start) / FRAME_BYTES
        val out = FloatArray(n)
        for (f in 0 until n) {
            var s = 0.0
            var i = start + f * FRAME_BYTES
            val stop = i + FRAME_BYTES
            while (i < stop) {
                val v = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xff)).toShort().toDouble()
                s += v * v
                i += 2
            }
            out[f] = kotlin.math.sqrt(s / (FRAME_BYTES / 2)).toFloat()
        }
        return out
    }
}
