package com.rollingrecorder

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.delay
import kotlinx.io.IOException
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.setActive
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVPlayerItemStatusFailed
import platform.AVFoundation.AVPlayerItemStatusReadyToPlay
import platform.AVFoundation.currentItem
import platform.AVFoundation.currentTime
import platform.AVFoundation.duration
import platform.AVFoundation.pause
import platform.AVFoundation.play
import platform.AVFoundation.rate
import platform.AVFoundation.seekToTime
import platform.CoreMedia.CMTimeGetSeconds
import platform.CoreMedia.CMTimeMakeWithSeconds
import platform.Foundation.NSURL

/** One AVPlayer with Compose-observable state, streaming a note's audio from the server. Call [tick] while playing. */
@OptIn(ExperimentalForeignApi::class)
class IosPlayer : Playback {
    private var player: AVPlayer? = null
    /** The note being played, for the mini player. */
    var note by mutableStateOf<Note?>(null); private set
    private val segments get() = note?.segments ?: emptyList()

    override var noteId by mutableStateOf<String?>(null); private set
    override var playing by mutableStateOf(false); private set
    override var positionMs by mutableLongStateOf(0L); private set
    override var durationMs by mutableLongStateOf(0L); private set

    override suspend fun playNote(n: Note, url: String, sec: Double) {
        if (noteId != n.id) load(n, url)
        playFrom((sec * 1000).toLong())
    }

    private suspend fun load(n: Note, url: String) {
        unload()
        // Playback category: plays with the silent switch on, like a podcast app.
        // Not while listening or recording: that would take the microphone away. Those sessions play too.
        if (IosListener.status == Status.STOPPED && !IosCapture.active) {
            AVAudioSession.sharedInstance().setCategory(AVAudioSessionCategoryPlayback, null)
            AVAudioSession.sharedInstance().setActive(true, null)
        }
        val item = AVPlayerItem(uRL = NSURL(string = url))
        val p = AVPlayer(playerItem = item)
        var waited = 0
        while (item.status != AVPlayerItemStatusReadyToPlay) {
            if (item.status == AVPlayerItemStatusFailed) throw IOException(item.error?.localizedDescription ?: "Could not open the recording")
            if (waited > 30_000) throw IOException("The recording took too long to start")
            delay(100); waited += 100
        }
        val secs = CMTimeGetSeconds(item.duration)
        player = p
        note = n
        noteId = n.id
        positionMs = 0
        // Browser recordings often carry no duration: fall back to the transcript's.
        durationMs = if (secs.isFinite() && secs > 0) (secs * 1000).toLong() else ((n.duration ?: 0.0) * 1000).toLong()
    }

    override fun unload() {
        player?.pause()
        player = null
        note = null
        noteId = null
        playing = false
        positionMs = 0
        durationMs = 0
    }

    override fun turnIndex(): Int = turnAt(segments, positionMs / 1000.0)

    override fun stepTurn(d: Int) {
        if (segments.isEmpty()) return
        val i = (turnIndex() + d).coerceIn(0, segments.size - 1)
        playFrom((segments[i].start * 1000).toLong())
    }

    override fun toggle() {
        val p = player ?: return
        if (playing) { p.pause(); playing = false } else { p.play(); playing = true }
    }

    private fun playFrom(ms: Long) {
        val p = player ?: return
        seek(ms)
        p.play()
        playing = true
    }

    override fun seek(ms: Long) {
        val at = if (durationMs > 0) ms.coerceIn(0, durationMs) else ms.coerceAtLeast(0)
        player?.seekToTime(CMTimeMakeWithSeconds(at / 1000.0, 600))
        positionMs = at
    }

    /** Reads the playhead; also notices the end of the recording. */
    fun tick() {
        val p = player ?: return
        val secs = CMTimeGetSeconds(p.currentTime())
        if (secs.isFinite()) positionMs = (secs * 1000).toLong()
        if (playing && p.rate == 0f && durationMs > 0 && positionMs >= durationMs - 250) { playing = false; positionMs = durationMs }
    }
}
