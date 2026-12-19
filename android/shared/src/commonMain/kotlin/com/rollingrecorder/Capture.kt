package com.rollingrecorder

/** A recording or picked file kept on the phone until Turnwise has it. */
data class Pending(val path: String, val name: String, val createdSec: Long, val sizeBytes: Long)

/** The phone's microphone and its waiting-to-send files. iOS: AVAudioRecorder into the app's Documents/pending. */
interface Capture {
    val recording: Boolean
    val paused: Boolean
    val elapsedSec: Double
    /** Input level 0..1, for the meter. */
    val level: Float
    /** Files waiting to be sent, newest first. Changes when [version] does. */
    val version: Int
    fun pending(): List<Pending>

    /** Throws with a readable message if the microphone is refused or busy. */
    suspend fun start()
    /** Ends the recording and returns its file, now in [pending]. */
    fun stop(): Pending?
    fun tick()
    fun discard(p: Pending)
    fun read(p: Pending): ByteArray
    /** The system file picker; the chosen file is copied into [pending]. Null if cancelled. */
    suspend fun pickFile(): Pending?
}
