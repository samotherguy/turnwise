package com.rollingrecorder

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.cinterop.readValue
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.AVFAudio.AVAudioApplication
import platform.AVFAudio.AVAudioApplicationRecordPermissionDenied
import platform.AVFAudio.AVAudioApplicationRecordPermissionGranted
import platform.AVFAudio.AVAudioEngine
import platform.AVFAudio.AVAudioEngineConfigurationChangeNotification
import platform.AVFAudio.AVAudioFile
import platform.AVFAudio.AVAudioPCMBuffer
import platform.AVFAudio.AVAudioPlayer
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryOptionAllowBluetoothA2DP
import platform.AVFAudio.AVAudioSessionCategoryOptionDefaultToSpeaker
import platform.AVFAudio.AVAudioSessionCategoryOptionMixWithOthers
import platform.AVFAudio.AVAudioSessionCategoryPlayAndRecord
import platform.AVFAudio.AVAudioSessionInterruptionNotification
import platform.AVFAudio.AVAudioSessionInterruptionTypeBegan
import platform.AVFAudio.AVAudioSessionInterruptionTypeKey
import platform.AVFAudio.AVAudioSessionMediaServicesWereResetNotification
import platform.AVFAudio.AVAudioSessionModeDefault
import platform.AVFAudio.AVEncoderBitRateKey
import platform.AVFAudio.AVFormatIDKey
import platform.AVFAudio.AVNumberOfChannelsKey
import platform.AVFAudio.AVSampleRateKey
import platform.AVFAudio.setActive
import platform.AVFoundation.AVAssetExportPresetPassthrough
import platform.AVFoundation.AVAssetExportPresetAppleM4A
import platform.AVFoundation.AVAssetExportSession
import platform.AVFoundation.AVAssetExportSessionStatusCompleted
import platform.AVFoundation.AVFileTypeAppleM4A
import platform.AVFoundation.AVFileTypeMPEG4
import platform.AVFoundation.AVMediaTypeAudio
import platform.AVFoundation.AVMutableComposition
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.addMutableTrackWithMediaType
import platform.AVFoundation.duration
import platform.AVFoundation.tracksWithMediaType
import platform.AVFoundation.AVAssetTrack
import platform.CoreAudioTypes.kAudioFormatMPEG4AAC
import platform.CoreMedia.CMTimeAdd
import platform.CoreMedia.CMTimeGetSeconds
import platform.CoreMedia.CMTimeMakeWithSeconds
import platform.CoreMedia.CMTimeRangeMake
import platform.CoreMedia.kCMTimeZero
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSError
import platform.Foundation.NSFileManager
import platform.Foundation.NSLock
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNumber
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUserDefaults
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.writeToFile
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import kotlin.coroutines.resume
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * The always-on listener for iPhone: the microphone through AVAudioEngine into a rolling buffer of
 * 30-second AAC chunks named "<startMs>_<endMs>.m4a", with one loudness byte per second beside each
 * in a ".lvl" file (the same layout and scale as the Android app). Chunks older than the window are
 * deleted. A call or Siri pauses it, and it carries on when they end. iOS gives no way to start it
 * again after the app is swiped away or the phone restarts: opening the app does that.
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
object IosListener {
    var status by mutableStateOf(Status.STOPPED); private set
    /** Bumped when a chunk is closed or deleted. */
    var tick by mutableIntStateOf(0); private set
    /** The chunk being written: its start and loudness per second so far. */
    var live by mutableStateOf<Blocks.Span?>(null); private set
    var error by mutableStateOf<String?>(null); private set

    private const val CHUNK_MS = 30_000L
    private val defaults = NSUserDefaults.standardUserDefaults

    /** Whether the user wants it on; survives restarts so opening the app resumes listening. */
    var wanted: Boolean
        get() = defaults.boolForKey("listen_on")
        private set(v) { defaults.setBool(v, "listen_on") }

    var windowHours: Int
        get() = defaults.integerForKey("listen_window_hours").toInt().takeIf { it > 0 } ?: 2
        set(v) { defaults.setInteger(v.toLong(), "listen_window_hours"); prune() }

    val dir: String by lazy {
        val base = NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true).first() as String
        val d = "$base/buffer"
        NSFileManager.defaultManager.createDirectoryAtPath(d, true, null, null)
        // Hours of audio do not belong in iCloud backups.
        NSURL.fileURLWithPath(d).setResourceValue(true, NSURLIsExcludedFromBackupKey, null)
        d
    }

    private var engine: AVAudioEngine? = null
    private val lock = NSLock()
    // Written on the tap thread, under [lock].
    private var file: AVAudioFile? = null
    private var chunkStart = 0L
    private var levels = ArrayList<Byte>(32)
    private var secSamples = 0
    private var secSumSq = 0.0
    private var sampleRate = 48_000.0
    private var flushRequested = false
    private var observersAdded = false

    private fun nowMs() = (NSDate().timeIntervalSince1970 * 1000).toLong()

    /** A short diary of starts, stops, interruptions and errors (buffer/listener.log, last 20 kB), for diagnosis. */
    private fun log(msg: String) {
        val p = "$dir/listener.log"
        val old = readBytes(p).decodeToString().takeLast(20_000)
        writeBytes(p, (old + "${clock(nowMs())}:${(nowMs() / 1000 % 60).toString().padStart(2, '0')} $msg\n").encodeToByteArray())
    }
    private fun main(block: () -> Unit) = dispatch_async(dispatch_get_main_queue(), block)

    private var lastBatteryLog = 0L
    /** Every 10 minutes while listening, the battery level and whether it is charging, for battery tests. */
    private fun logBattery() {
        if (nowMs() - lastBatteryLog < 600_000) return
        lastBatteryLog = nowMs()
        val d = platform.UIKit.UIDevice.currentDevice
        d.batteryMonitoringEnabled = true
        val level = d.batteryLevel
        val state = when (d.batteryState) {
            platform.UIKit.UIDeviceBatteryState.UIDeviceBatteryStateCharging -> "charging"
            platform.UIKit.UIDeviceBatteryState.UIDeviceBatteryStateFull -> "full"
            platform.UIKit.UIDeviceBatteryState.UIDeviceBatteryStateUnplugged -> "on battery"
            else -> "unknown"
        }
        log("battery ${if (level < 0) "?" else "${(level * 100).toInt()}%"} ($state)")
    }

    /** Closed chunks, oldest first, with their loudness. */
    fun chunks(): List<Blocks.Span> =
        (NSFileManager.defaultManager.contentsOfDirectoryAtPath(dir, null) ?: emptyList<Any>())
            .mapNotNull { it as? String }.filter { it.endsWith(".m4a") }
            .mapNotNull { n ->
                val p = n.removeSuffix(".m4a").split("_")
                val s = p.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
                val e = p.getOrNull(1)?.toLongOrNull() ?: return@mapNotNull null
                Blocks.Span(s, e, readBytes("$dir/${s}_$e.lvl"))
            }.sortedBy { it.startMs }

    suspend fun start() {
        if (engine != null) return
        error = null
        val app = AVAudioApplication.sharedInstance()
        val allowed = when (app.recordPermission) {
            AVAudioApplicationRecordPermissionGranted -> true
            AVAudioApplicationRecordPermissionDenied -> false
            else -> suspendCancellableCoroutine { c -> AVAudioApplication.requestRecordPermissionWithCompletionHandler { c.resume(it) } }
        }
        if (!allowed) throw IllegalStateException("Turnwise may not use the microphone. Allow it in Settings › Privacy › Microphone.")
        wanted = true
        addObservers()
        cleanupPartials()
        status = Status.STARTING
        log("start requested")
        // Just after the app comes to the front iOS often refuses the microphone for a second or two
        // (avfaudio error 2003329396), so a failed first try is retried rather than given up on.
        try { startEngine(); error = null } catch (t: Throwable) {
            log("start failed, retrying: ${t.message}")
            status = Status.PAUSED
            error = t.message
            restartSoon(firstDelayMs = 1_000)
        }
    }

    fun stop() {
        log("stopped by the user")
        wanted = false
        stopEngine()
        status = Status.STOPPED
        if (!IosCapture.active) AVAudioSession.sharedInstance().setActive(false, null)
    }

    /** Opens the app with listening on if the user left it on. */
    suspend fun resumeIfWanted() {
        if (wanted && engine == null) runCatching { start() }.onFailure { error = it.message }
    }

    /** Sets the shared session up for recording alongside other apps' audio. */
    fun activateSession() {
        val session = AVAudioSession.sharedInstance()
        memScoped {
            val err = alloc<ObjCObjectVar<NSError?>>()
            session.setCategory(
                AVAudioSessionCategoryPlayAndRecord, AVAudioSessionModeDefault,
                AVAudioSessionCategoryOptionMixWithOthers or AVAudioSessionCategoryOptionDefaultToSpeaker or AVAudioSessionCategoryOptionAllowBluetoothA2DP,
                err.ptr,
            )
            if (!session.setActive(true, err.ptr)) throw IllegalStateException("The microphone is busy: ${err.value?.localizedDescription}")
        }
    }

    private fun startEngine() {
        activateSession()
        val e = AVAudioEngine()
        val input = e.inputNode
        val format = input.outputFormatForBus(0u)
        if (format.sampleRate <= 0.0) throw IllegalStateException("No microphone is available right now")
        sampleRate = format.sampleRate
        lock.lock()
        try { openChunk(format.channelCount.toInt()) } finally { lock.unlock() }
        input.installTapOnBus(0u, 4096u, format) { buffer, _ -> buffer?.let(::onAudio) }
        e.prepare()
        memScoped {
            val err = alloc<ObjCObjectVar<NSError?>>()
            if (!e.startAndReturnError(err.ptr)) {
                input.removeTapOnBus(0u)
                lock.lock(); try { closeChunk() } finally { lock.unlock() }
                throw IllegalStateException("Could not start listening: ${err.value?.localizedDescription}")
            }
        }
        engine = e
        status = Status.RECORDING
        log("recording (app state ${platform.UIKit.UIApplication.sharedApplication.applicationState})")
    }

    private fun stopEngine() {
        val e = engine ?: return
        engine = null
        e.inputNode.removeTapOnBus(0u)
        e.stop()
        lock.lock()
        try { closeChunk() } finally { lock.unlock() }
        live = null
        tick++
    }

    // --- The tap thread -------------------------------------------------------------------------

    /**
     * Also handed every microphone buffer while listening, on the audio thread. Dictation sets it so
     * that it can share the running microphone instead of starting a second one.
     */
    var tap: ((AVAudioPCMBuffer) -> Unit)? = null

    /** The microphone's format while listening, for a [tap]. */
    val inputFormat: platform.AVFAudio.AVAudioFormat? get() = engine?.inputNode?.outputFormatForBus(0u)

    private fun onAudio(buffer: AVAudioPCMBuffer) {
        tap?.invoke(buffer)
        lock.lock()
        try {
            val f = file ?: return
            f.writeFromBuffer(buffer, null)
            val n = buffer.frameLength.toInt()
            val ch = buffer.floatChannelData?.get(0)
            if (ch != null) for (i in 0 until n) {
                val v = ch[i].toDouble()
                secSumSq += v * v
                if (++secSamples >= sampleRate.toInt()) flushLevel()
            }
            val l = levels.toByteArray()
            val s = chunkStart
            main { if (engine != null) live = Blocks.Span(s, s + l.size * 1000L, l) }
            if (flushRequested || nowMs() - chunkStart >= CHUNK_MS) {
                flushRequested = false
                val channels = f.processingFormat.channelCount.toInt()
                closeChunk()
                openChunk(channels)
                main { tick++; prune(); logBattery() }
            }
        } finally { lock.unlock() }
    }

    private fun flushLevel() {
        if (secSamples == 0) return
        val rms = sqrt(secSumSq / secSamples)
        val db = if (rms > 0) 20 * log10(rms) else -120.0
        levels += ((db + 60.0) / 45.0 * 255.0).toInt().coerceIn(0, 255).toByte()
        secSamples = 0; secSumSq = 0.0
    }

    private fun openChunk(channels: Int) {
        chunkStart = nowMs()
        levels = ArrayList(32); secSamples = 0; secSumSq = 0.0
        val settings = mapOf<Any?, Any?>(
            AVFormatIDKey to kAudioFormatMPEG4AAC.toInt(),
            AVSampleRateKey to sampleRate,
            AVNumberOfChannelsKey to channels,
            AVEncoderBitRateKey to 48_000,
        )
        memScoped {
            val err = alloc<ObjCObjectVar<NSError?>>()
            file = AVAudioFile(forWriting = NSURL.fileURLWithPath("$dir/$chunkStart.part.m4a"), settings = settings, error = err.ptr)
            if (file == null) main { error = "Could not write the buffer: ${err.value?.localizedDescription}" }
        }
    }

    /** Ends the chunk being written and gives it its final name. Call under [lock]. */
    private fun closeChunk() {
        val f = file ?: return
        file = null
        if (secSamples >= sampleRate.toInt() / 4) flushLevel()
        f.close()
        val end = nowMs()
        val fm = NSFileManager.defaultManager
        val part = "$dir/$chunkStart.part.m4a"
        if (levels.isEmpty()) { fm.removeItemAtPath(part, null); return }
        fm.moveItemAtPath(part, "$dir/${chunkStart}_$end.m4a", null)
        writeBytes("$dir/${chunkStart}_$end.lvl", levels.toByteArray())
    }

    // --- Interruptions ---------------------------------------------------------------------------

    private fun addObservers() {
        if (observersAdded) return
        observersAdded = true
        val nc = NSNotificationCenter.defaultCenter
        nc.addObserverForName(AVAudioSessionInterruptionNotification, null, NSOperationQueue.mainQueue) { n ->
            if (!wanted) return@addObserverForName
            val type = (n?.userInfo?.get(AVAudioSessionInterruptionTypeKey) as? NSNumber)?.unsignedLongValue
            // iOS does not always say when an interruption is over (iPhone Mirroring ending is one case),
            // so keep trying from the start rather than wait for "ended".
            log("interruption ${if (type == AVAudioSessionInterruptionTypeBegan) "began" else "ended"}")
            if (type == AVAudioSessionInterruptionTypeBegan) { stopEngine(); status = Status.PAUSED; restartSoon(firstDelayMs = 3_000) }
            else restartSoon()
        }
        nc.addObserverForName(UIApplicationDidBecomeActiveNotification, null, NSOperationQueue.mainQueue) { _ ->
            if (wanted && engine == null) restartSoon(firstDelayMs = 0)
        }
        nc.addObserverForName(AVAudioEngineConfigurationChangeNotification, null, NSOperationQueue.mainQueue) { _ ->
            // A headset plugged in or a category change: the engine stops itself, start it again.
            if (wanted && engine != null) { log("configuration changed"); stopEngine(); restartSoon() }
        }
        nc.addObserverForName(AVAudioSessionMediaServicesWereResetNotification, null, NSOperationQueue.mainQueue) { _ ->
            if (wanted) { engine = null; lock.lock(); try { closeChunk() } finally { lock.unlock() }; restartSoon() }
        }
    }

    private var retrying = false

    /** Tries to get the microphone back, every few seconds, until it works or the user stops. */
    private var retryJob: kotlinx.coroutines.Job? = null

    private fun restartSoon(firstDelayMs: Long = 300) {
        if (retrying) { if (firstDelayMs == 0L) { retryJob?.cancel(); retrying = false } else return }
        retrying = true
        retryJob = kotlinx.coroutines.MainScope().launch {
            var attempt = 0
            while (wanted && engine == null) {
                delay(if (attempt == 0) firstDelayMs else 5_000)
                if (!wanted) break
                try { startEngine(); error = null } catch (t: Throwable) {
                    status = Status.PAUSED
                    error = t.message
                    log("restart failed: ${t.message}")
                }
                attempt++
            }
            retrying = false
        }
    }

    // --- The buffer ------------------------------------------------------------------------------

    fun prune() {
        val cutoff = nowMs() - windowHours * 3_600_000L
        val fm = NSFileManager.defaultManager
        var removed = false
        for (c in chunks()) if (c.endMs < cutoff && c.startMs !in pinned) {
            fm.removeItemAtPath("$dir/${c.startMs}_${c.endMs}.m4a", null)
            fm.removeItemAtPath("$dir/${c.startMs}_${c.endMs}.lvl", null)
            removed = true
        }
        if (removed) tick++
    }

    private fun cleanupPartials() {
        val fm = NSFileManager.defaultManager
        (fm.contentsOfDirectoryAtPath(dir, null) ?: emptyList<Any>()).mapNotNull { it as? String }
            .filter { it.contains(".part") }.forEach { fm.removeItemAtPath("$dir/$it", null) }
    }

    private val pinned = mutableSetOf<Long>()

    /**
     * Joins the buffer from [fromMs] to [toMs] into one .m4a at [out], without re-encoding.
     * Returns its length in milliseconds. The chunk being written is closed first if the range reaches into it.
     */
    suspend fun cut(fromMs: Long, toMs: Long, out: String): Long {
        require(toMs > fromMs) { "The selected range is empty" }
        if (engine != null && toMs > (chunks().lastOrNull()?.endMs ?: 0L)) {
            val before = tick
            lock.lock(); flushRequested = true; lock.unlock()
            var waited = 0
            while (tick == before && waited < 2_000) { delay(50); waited += 50 }
        }
        val parts = chunks().filter { it.endMs > fromMs && it.startMs < toMs }
        if (parts.isEmpty()) throw IllegalStateException("Nothing was recorded in that range")
        parts.forEach { pinned += it.startMs }
        try {
            val comp = AVMutableComposition()
            val track = comp.addMutableTrackWithMediaType(AVMediaTypeAudio, 0)
                ?: throw IllegalStateException("Could not join the recording")
            var cursor = kCMTimeZero.readValue()
            for (c in parts) {
                val asset = AVURLAsset(uRL = NSURL.fileURLWithPath("$dir/${c.startMs}_${c.endMs}.m4a"), options = null)
                val src = asset.tracksWithMediaType(AVMediaTypeAudio).firstOrNull() as? AVAssetTrack ?: continue
                val len = CMTimeGetSeconds(asset.duration)
                val from = ((fromMs - c.startMs) / 1000.0).coerceIn(0.0, len)
                val to = ((toMs - c.startMs) / 1000.0).coerceIn(from, len)
                if (to - from < 0.05) continue
                val range = CMTimeRangeMake(CMTimeMakeWithSeconds(from, 48_000), CMTimeMakeWithSeconds(to - from, 48_000))
                memScoped {
                    val err = alloc<ObjCObjectVar<NSError?>>()
                    if (!track.insertTimeRange(range, src, cursor, err.ptr)) throw IllegalStateException("Could not join the recording: ${err.value?.localizedDescription}")
                }
                cursor = CMTimeAdd(cursor, CMTimeMakeWithSeconds(to - from, 48_000))
            }
            // Copying the AAC as it is is fastest and keeps the file small. iOS refuses that for a joined track
            // in the M4A container (-16976) but not in plain MP4, which is the same AAC in the same box
            // structure, so the file still plays and uploads as .m4a. Encoding again is only the fallback.
            var last: String? = null
            for ((preset, type) in listOf(AVAssetExportPresetPassthrough to AVFileTypeMPEG4, AVAssetExportPresetAppleM4A to AVFileTypeAppleM4A)) {
                NSFileManager.defaultManager.removeItemAtPath(out, null)
                val export = AVAssetExportSession(asset = comp, presetName = preset)
                export.outputURL = NSURL.fileURLWithPath(out)
                export.outputFileType = type
                suspendCancellableCoroutine { c -> export.exportAsynchronouslyWithCompletionHandler { c.resume(Unit) } }
                if (export.status == AVAssetExportSessionStatusCompleted) return (CMTimeGetSeconds(cursor) * 1000).toLong()
                last = export.error?.localizedDescription
            }
            throw IllegalStateException(last ?: "Could not save the recording")
        } finally {
            parts.forEach { pinned -= it.startMs }
        }
    }
}

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal fun readBytes(path: String): ByteArray {
    val d = NSData.dataWithContentsOfFile(path) ?: return ByteArray(0)
    val out = ByteArray(d.length.toInt())
    if (out.isNotEmpty()) out.usePinned { platform.posix.memcpy(it.addressOf(0), d.bytes, d.length) }
    return out
}

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal fun writeBytes(path: String, bytes: ByteArray) {
    val d = if (bytes.isEmpty()) NSData() else bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }
    d.writeToFile(path, true)
}

/** Previews a cut of the buffer from a local file. Call [tick] while playing. */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
class IosClipPlayer : ClipPreview {
    private var player: AVAudioPlayer? = null
    override var title by mutableStateOf(""); private set
    override var ready by mutableStateOf(false); private set
    override var playing by mutableStateOf(false); private set
    override var positionMs by mutableStateOf(0L); private set
    override var durationMs by mutableStateOf(0L); private set

    fun load(path: String, title: String) {
        unload()
        if (IosListener.status == Status.STOPPED && !IosCapture.active) {
            AVAudioSession.sharedInstance().setCategory(platform.AVFAudio.AVAudioSessionCategoryPlayback, null)
            AVAudioSession.sharedInstance().setActive(true, null)
        }
        val p = memScoped {
            val err = alloc<ObjCObjectVar<NSError?>>()
            AVAudioPlayer(contentsOfURL = NSURL.fileURLWithPath(path), error = err.ptr)
                ?: throw IllegalStateException("Could not open the preview: ${err.value?.localizedDescription}")
        }
        p.prepareToPlay()
        player = p
        this.title = title
        durationMs = (p.duration * 1000).toLong()
        positionMs = 0
        ready = true
    }

    fun unload() {
        player?.stop(); player = null
        ready = false; playing = false; positionMs = 0; durationMs = 0; title = ""
    }

    override fun toggle() {
        val p = player ?: return
        if (playing) { p.pause(); playing = false } else { p.play(); playing = true }
    }

    override fun seek(ms: Long) {
        val p = player ?: return
        val at = ms.coerceIn(0, durationMs)
        p.currentTime = at / 1000.0
        positionMs = at
    }

    override fun playFrom(ms: Long) { seek(ms); player?.play(); playing = player != null }

    fun tick() {
        val p = player ?: return
        positionMs = (p.currentTime * 1000).toLong()
        if (playing && !p.playing) { playing = false }
    }
}
