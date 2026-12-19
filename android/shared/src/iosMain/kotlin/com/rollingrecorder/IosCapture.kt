package com.rollingrecorder

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.value
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.AVFAudio.AVAudioApplication
import platform.AVFAudio.AVAudioApplicationRecordPermissionDenied
import platform.AVFAudio.AVAudioApplicationRecordPermissionGranted
import platform.AVFAudio.AVAudioRecorder
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryOptionAllowBluetoothHFP
import platform.AVFAudio.AVAudioSessionCategoryOptionDefaultToSpeaker
import platform.AVFAudio.AVAudioSessionCategoryPlayAndRecord
import platform.AVFAudio.AVAudioSessionInterruptionNotification
import platform.AVFAudio.AVAudioSessionInterruptionTypeBegan
import platform.AVFAudio.AVAudioSessionInterruptionTypeKey
import platform.AVFAudio.AVAudioSessionModeDefault
import platform.AVFAudio.AVEncoderAudioQualityKey
import platform.AVFAudio.AVEncoderBitRateKey
import platform.AVFAudio.AVFormatIDKey
import platform.AVFAudio.AVNumberOfChannelsKey
import platform.AVFAudio.AVSampleRateKey
import platform.AVFAudio.AVAudioQualityHigh
import platform.AVFAudio.setActive
import platform.CoreAudioTypes.kAudioFormatMPEG4AAC
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSError
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNumber
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSURL
import platform.Foundation.NSUserDomainMask
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.timeIntervalSince1970
import platform.UIKit.UIApplication
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UIKit.UIViewController
import platform.UniformTypeIdentifiers.UTTypeAudio
import platform.UniformTypeIdentifiers.UTTypeMPEG4Movie
import platform.UniformTypeIdentifiers.UTTypeQuickTimeMovie
import platform.darwin.NSObject
import platform.posix.memcpy
import kotlin.coroutines.resume
import kotlin.math.pow

/**
 * The microphone through AVAudioRecorder: AAC in .m4a, mono 32 kHz, 64 kbit/s (about 29 MB an hour).
 * Files wait in Documents/pending until Turnwise has them; the creation time is kept in the file name.
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
class IosCapture : Capture {
    companion object {
        /** True while the Record tab is recording, so the listener and players leave the session alone. */
        var active = false; private set
    }
    override var recording by mutableStateOf(false); private set
    override var paused by mutableStateOf(false); private set
    override var elapsedSec by mutableDoubleStateOf(0.0); private set
    override var level by mutableFloatStateOf(0f); private set
    override var version by mutableIntStateOf(0); private set

    private var recorder: AVAudioRecorder? = null
    private var current: String? = null
    private val fm = NSFileManager.defaultManager
    private var pickerDelegate: NSObject? = null   // UIKit holds the delegate weakly

    private val dir: String by lazy {
        val docs = fm.URLsForDirectory(NSDocumentDirectory, NSUserDomainMask).first() as NSURL
        val d = docs.path!! + "/pending"
        fm.createDirectoryAtPath(d, true, null, null)
        d
    }

    init {
        // A call or Siri pauses the recorder; carry on when the interruption ends.
        NSNotificationCenter.defaultCenter.addObserverForName(AVAudioSessionInterruptionNotification, null, NSOperationQueue.mainQueue) { n ->
            val type = (n?.userInfo?.get(AVAudioSessionInterruptionTypeKey) as? NSNumber)?.unsignedLongValue
            val r = recorder ?: return@addObserverForName
            if (type == AVAudioSessionInterruptionTypeBegan) paused = true
            else {
                paused = false
                AVAudioSession.sharedInstance().setActive(true, null)
                r.record()
            }
        }
    }

    private fun now() = NSDate().timeIntervalSince1970.toLong()

    override fun pending(): List<Pending> =
        (fm.contentsOfDirectoryAtPath(dir, null) ?: emptyList<Any>()).mapNotNull { it as? String }
            .filter { !it.startsWith(".") && "$dir/$it" != current }
            .mapNotNull { name ->
                val created = name.substringBefore("__").toLongOrNull() ?: return@mapNotNull null
                val size = (fm.attributesOfItemAtPath("$dir/$name", null)?.get(NSFileSize) as? NSNumber)?.longLongValue ?: 0L
                Pending("$dir/$name", name.substringAfter("__"), created, size)
            }
            .sortedByDescending { it.createdSec }

    override suspend fun start() {
        if (recording) return
        val app = AVAudioApplication.sharedInstance()
        val allowed = when (app.recordPermission) {
            AVAudioApplicationRecordPermissionGranted -> true
            AVAudioApplicationRecordPermissionDenied -> false
            else -> suspendCancellableCoroutine { c -> AVAudioApplication.requestRecordPermissionWithCompletionHandler { c.resume(it) } }
        }
        if (!allowed) throw IllegalStateException("Turnwise may not use the microphone. Allow it in Settings › Privacy › Microphone.")

        val session = AVAudioSession.sharedInstance()
        memScoped {
            val err = alloc<ObjCObjectVar<NSError?>>()
            session.setCategory(
                AVAudioSessionCategoryPlayAndRecord, AVAudioSessionModeDefault,
                AVAudioSessionCategoryOptionDefaultToSpeaker or AVAudioSessionCategoryOptionAllowBluetoothHFP, err.ptr,
            )
            if (!session.setActive(true, err.ptr)) throw IllegalStateException("The microphone is busy: ${err.value?.localizedDescription}")
        }

        val created = now()
        val path = "$dir/${created}__Recording $created.m4a"
        val settings = mapOf<Any?, Any?>(
            AVFormatIDKey to kAudioFormatMPEG4AAC.toInt(),
            AVSampleRateKey to 32_000.0,
            AVNumberOfChannelsKey to 1,
            AVEncoderBitRateKey to 64_000,
            AVEncoderAudioQualityKey to AVAudioQualityHigh.toInt(),
        )
        val r = memScoped {
            val err = alloc<ObjCObjectVar<NSError?>>()
            AVAudioRecorder(NSURL.fileURLWithPath(path), settings, err.ptr)
                ?: throw IllegalStateException("Could not start recording: ${err.value?.localizedDescription}")
        }
        r.meteringEnabled = true
        if (!r.record()) throw IllegalStateException("Could not start recording")
        recorder = r; current = path; active = true
        recording = true; paused = false; elapsedSec = 0.0; level = 0f
    }

    override fun tick() {
        val r = recorder ?: return
        elapsedSec = r.currentTime
        r.updateMeters()
        // -50 dB and below reads as silence; 0 dB is full scale.
        val db = r.averagePowerForChannel(0u).toDouble().coerceIn(-50.0, 0.0)
        level = 10.0.pow(db / 40).toFloat().let { ((it - 0.056f) / 0.944f).coerceIn(0f, 1f) }
    }

    override fun stop(): Pending? {
        val r = recorder ?: return null
        r.stop()
        recorder = null; recording = false; paused = false; level = 0f; active = false
        val path = current; current = null
        // The listener keeps the microphone: give it back its own session settings.
        if (IosListener.status != Status.STOPPED) runCatching { IosListener.activateSession() }
        else AVAudioSession.sharedInstance().setActive(false, null)
        version++
        return pending().firstOrNull { it.path == path }
    }

    override fun discard(p: Pending) { fm.removeItemAtPath(p.path, null); version++ }

    override fun read(p: Pending): ByteArray {
        val data = NSData.dataWithContentsOfFile(p.path) ?: throw IllegalStateException("The recording file is missing")
        val n = data.length.toInt()
        val out = ByteArray(n)
        if (n > 0) out.usePinned { memcpy(it.addressOf(0), data.bytes, data.length) }
        return out
    }

    override suspend fun pickFile(): Pending? = suspendCancellableCoroutine { c ->
        val picker = UIDocumentPickerViewController(
            forOpeningContentTypes = listOf(UTTypeAudio, UTTypeMPEG4Movie, UTTypeQuickTimeMovie), asCopy = true,
        )
        val delegate = object : NSObject(), UIDocumentPickerDelegateProtocol {
            override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
                pickerDelegate = null
                val url = didPickDocumentsAtURLs.firstOrNull() as? NSURL
                c.resume(url?.let { adopt(it) })
            }
            override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) {
                pickerDelegate = null
                if (c.isActive) c.resume(null)
            }
        }
        pickerDelegate = delegate
        picker.delegate = delegate
        topController()?.presentViewController(picker, true, null) ?: c.resume(null)
    }

    /** Moves a picked copy into pending, named with its own creation time when the file has one. */
    private fun adopt(url: NSURL): Pending? {
        val src = url.path ?: return null
        val attrs = fm.attributesOfItemAtPath(src, null)
        val created = ((attrs?.get(platform.Foundation.NSFileCreationDate) as? NSDate)?.timeIntervalSince1970?.toLong() ?: now())
        val name = url.lastPathComponent ?: "upload.m4a"
        val dest = "$dir/${created}__$name"
        fm.removeItemAtPath(dest, null)
        if (!fm.moveItemAtPath(src, dest, null)) return null
        version++
        return pending().firstOrNull { it.path == dest }
    }

    private fun topController(): UIViewController? {
        @Suppress("DEPRECATION")
        var vc = UIApplication.sharedApplication.keyWindow?.rootViewController
        while (vc?.presentedViewController != null) vc = vc.presentedViewController
        return vc
    }
}
