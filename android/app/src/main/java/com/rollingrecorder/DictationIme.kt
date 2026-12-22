package com.rollingrecorder

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.inputmethodservice.InputMethodService
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.automirrored.rounded.KeyboardReturn
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.log10
import kotlin.math.sqrt
import kotlin.random.Random

private const val TAG = "DictationIme"
private val Green = Color(0xFF1CBA54)

/**
 * The Turnwise keyboard: tap to talk, see the words as they're heard, tap ✓ and the cleaned-up text goes in.
 *
 * Unlike the iPhone, an Android keyboard may use the microphone itself, so there is no trip to the app.
 * While Listen is recording it borrows Listen's microphone; otherwise it opens its own. The audio is fed live to
 * Android's speech recogniser (for the preview, and for the text in "This phone" mode) and, in "Server" mode,
 * sent to the Turnwise server when you tap ✓, falling back to the phone's text if the server is slow or away.
 */
class DictationIme : InputMethodService(), LifecycleOwner, SavedStateRegistryOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var settings: Settings

    enum class Phase { IDLE, LISTENING, WORKING }
    var phase by mutableStateOf(Phase.IDLE)
    var note by mutableStateOf("")
    var level by mutableFloatStateOf(0f)
    var live by mutableStateOf("")
    var offerSwitch by mutableStateOf(false)
    /** The last dictation as typed, so Undo can take it out again; cleared once you type or move on. */
    var lastInserted by mutableStateOf("")
    /** What it last typed, to learn from words you change by hand, and the text from before a fix, for Undo fix. */
    private val memory = FixMemory()
    /** Undo fix is offered. */
    var canUndoFix by mutableStateOf(false)
    /** The server's last answer said what you said was an instruction about the text, not words to type. */
    @Volatile private var saidEdit = false
    /** A fix that couldn't be typed in, kept for the Paste button. */
    var pasteText by mutableStateOf<String?>(null)
    var canFix by mutableStateOf(false)
    /** Listening to what went wrong, not to a new dictation. */
    var fixing by mutableStateOf(false)
    /** Writing the fix, after ✓. */
    var fixingWork by mutableStateOf(false)
    /** What the last Fix suggested remembering; each is kept only if you tap it. */
    val lessons = androidx.compose.runtime.mutableStateListOf<Lesson>()
    /** Which recogniser writes the text, for the badge: "server", "device", or "fallback" when the server failed. */
    var engine by mutableStateOf("device")

    /** When listening began, for the timer, and when writing began, for the "taking longer" notice. */
    var startedAt by mutableStateOf(0L)
    var workingSince by mutableStateOf(0L)
    /** A password field: never dictate into it (anyone near could hear), offer the other keyboard instead. */
    var secure by mutableStateOf(false)
    /** Where the Tap to talk button is on screen. */
    var pill = androidx.compose.ui.geometry.Rect.Zero

    private var capture: MicCapture? = null
    private var recog: PhoneRecognizer? = null
    private var lastWarm = 0L
    /** Bumped by every new dictation and every cancel, so a cancelled one never types anything late. */
    private var generation = 0
    private var autoStop: kotlinx.coroutines.Job? = null
    /** With Turnwise AI on, the dictation so far goes to the server in pieces while you talk. */
    private var pieces: Pieces? = null
    private var pieceTick: kotlinx.coroutines.Job? = null
    /** Whether the keyboard is on screen, i.e. whether there is still a field to type into. */
    private var shown = false

    override fun onCreate() {
        super.onCreate()
        savedState.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        settings = Settings(this)
    }

    override fun onCreateInputView(): View {
        window.window?.decorView?.let {
            it.setViewTreeLifecycleOwner(this)
            it.setViewTreeSavedStateRegistryOwner(this)
        }
        return ComposeView(this).apply { setContent { KeyboardUi(this@DictationIme) } }
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        offerSwitch = shouldOfferSwitchingToNextInputMethod()
        if (phase == Phase.IDLE) note = ""
        lastInserted = ""
        shown = true
        refreshFix()
        learnFromEdits()      // back from another keyboard: did you change any of its words by hand?
        if (phase == Phase.IDLE) engine = if (settings.engine == "server") "server" else "device"
        val t = info?.inputType ?: 0
        val v = t and EditorInfo.TYPE_MASK_VARIATION
        secure = when (t and EditorInfo.TYPE_MASK_CLASS) {
            EditorInfo.TYPE_CLASS_TEXT -> v == EditorInfo.TYPE_TEXT_VARIATION_PASSWORD ||
                v == EditorInfo.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD || v == EditorInfo.TYPE_TEXT_VARIATION_WEB_PASSWORD
            EditorInfo.TYPE_CLASS_NUMBER -> v == EditorInfo.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        // Leaving the field mid-sentence keeps what you said: it is written down and copied, not lost.
        shown = false
        if (phase == Phase.LISTENING) done()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        super.onFinishInputView(finishingInput)
    }

    override fun onDestroy() {
        cancel()
        scope.cancel()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        super.onDestroy()
    }

    // MARK: actions

    fun talk() {
        if (phase != Phase.IDLE || secure) return
        lastInserted = ""
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            note = "Turnwise needs the microphone. Opening it so you can allow it."
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        if (settings.engine == "server") warm()
        engine = if (settings.engine == "server") "server" else "device"
        note = ""; live = ""; level = 0f
        val r = PhoneRecognizer(this, settings.language, settings.words, onFailed = { why ->
            // With nothing else to write it down, stop now and say why rather than keep "listening".
            if (settings.engine != "server" && phase == Phase.LISTENING) { cancel(); note = why }
        }) { heard -> live = heard }
        recog = r
        val c = MicCapture { pcm, n ->
            r.feed(pcm, n)
            val l = loudness(pcm, n)
            scope.launch { level = l }
        }
        try { c.start() } catch (t: Throwable) {
            Log.w(TAG, "microphone", t)
            r.cancel(); recog = null
            note = "The microphone is busy: ${t.message}"
            return
        }
        capture = c
        r.start()
        phase = Phase.LISTENING
        startedAt = System.currentTimeMillis()
        if (settings.engine == "server" && !fixing) {
            val ctx = context()
            val p = Pieces(ctx, styleFor(ctx))
            pieces = p
            pieceTick = scope.launch { while (true) { delay(500); p.check(c) } }
        }
        // Like Wispr Flow, a dictation ends by itself after five minutes.
        autoStop = scope.launch { delay(300_000); done() }
    }

    fun done() {
        if (phase != Phase.LISTENING) return
        val c = capture ?: return
        val r = recog ?: return
        capture = null; recog = null
        autoStop?.cancel()
        pieceTick?.cancel()
        val p = pieces; pieces = null
        val pcm = c.stop()
        Log.i(TAG, "audio: ${pcm.size / 32} ms")
        phase = Phase.WORKING
        workingSince = System.currentTimeMillis()
        val ctx = context()
        val style = styleFor(ctx)
        val g = ++generation
        Log.i(TAG, "done, fixing=$fixing")
        if (fixing) { fixing = false; finishFix(pcm, r, ctx, style, g); return }
        saidEdit = false
        scope.launch {
            // The server and the phone's own recogniser at the same time; the phone's text is the fallback.
            val fromServer = if (settings.engine == "server" && pcm.size > 3200) async(Dispatchers.IO) {
                // Sent in pieces while you talked: only the rest is left. If anything went wrong, send it whole.
                p?.takeIf { it.index > 0 }?.finish(pcm) ?: server(pcm, ctx, style)
            } else null
            val heard = r.finish()           // the phone's own text, after it has heard the end
            var text: String? = fromServer?.await()
            val from = if (text != null) "server" else "phone"
            if (text == null) text = if (settings.language.startsWith("hi")) Hinglish.latin(heard) else heard
            if (g == generation && settings.engine == "server" && from == "phone") engine = "fallback"
            if (g != generation) return@launch          // cancelled while it was being written
            val final = DictationCleanup.expand(DictationCleanup.rules(text, ctx, settings.words), settings.snippetsText)
            if (from == "server" && saidEdit && !secure) {
                // "Change it to…", "remove the last sentence": do it to the text instead of typing it.
                Log.i(TAG, "said an edit: $final")
                runFix(final, null, ctx, style, g, spoken = true)
                return@launch
            }
            phase = Phase.IDLE
            live = ""
            when {
                final.isNotBlank() -> {
                    settings.rememberDictation(final)
                    val ic = currentInputConnection
                    val before = ic?.getTextBeforeCursor(memory.typed.length + 1, 0)?.toString().orEmpty()
                    val gap = if (before.isEmpty() || before.endsWith(" ") || before.endsWith("\n")) "" else " "
                    val typed = shown && ic != null && ic.commitText(gap + final, 1)
                    if (typed) {
                        lastInserted = gap + final
                        memory.add(gap + final, before, System.currentTimeMillis())
                        canFix = true; canUndoFix = false; pasteText = null
                        lessons.clear()
                        window.window?.decorView?.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                        note = if (settings.engine == "server" && from == "phone") "Couldn't reach Turnwise AI, so this phone wrote it" else ""
                    } else {
                        // Nowhere to type it (the field closed): keep it on the clipboard rather than lose it.
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("Dictation", final))
                        note = "Couldn't type it there, so it's copied. Long-press a text box to paste."
                    }
                }
                r.problem != null -> note = r.problem!!
                else -> note = "Didn't catch anything. Try again a little closer."
            }
        }
    }

    /** Takes the last dictation back out, if it is still just before the cursor. */
    fun undo() {
        val ic = currentInputConnection ?: return
        val t = lastInserted
        if (t.isNotEmpty() && ic.getTextBeforeCursor(t.length, 0)?.toString() == t) ic.deleteSurroundingText(t.length, 0)
        lastInserted = ""
        note = ""
        memory.clear(); lessons.clear(); refreshFix()
    }

    /** The cursor moved or the text changed: Fix is offered whenever the box has text. */
    override fun onUpdateSelection(oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int, candidatesStart: Int, candidatesEnd: Int) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        if (phase == Phase.IDLE) refreshFix()
    }

    private fun refreshFix() {
        val ic = currentInputConnection
        canFix = !secure && ic != null && ((ic.getTextBeforeCursor(1, 0)?.length ?: 0) + (ic.getTextAfterCursor(1, 0)?.length ?: 0)) > 0
    }

    /** The text Fix covers: the whole box, or the paragraph you are in when the box is long. */
    private fun region(): Triple<String, Int, Int>? {
        val ic = currentInputConnection ?: return null
        val before = ic.getTextBeforeCursor(FixRegion.MAX + 1000, 0)?.toString().orEmpty()
        val after = ic.getTextAfterCursor(FixRegion.MAX + 1000, 0)?.toString().orEmpty()
        val (b, a) = FixRegion.pick(before, after)
        return Triple(before.takeLast(b) + after.take(a), b, a)
    }

    /** If you changed some of the words it typed (in another keyboard), asks the server which are worth remembering. */
    private fun learnFromEdits() {
        if (settings.engine != "server" || phase != Phase.IDLE) return
        val (box) = region() ?: return
        val typed = memory.edited(box, System.currentTimeMillis()) ?: return
        memory.settled(box.trim(), System.currentTimeMillis())
        scope.launch {
            val json = withContext(Dispatchers.IO) {
                post("/api/dictate/learn", listOf("typed" to typed, "edited" to box.trim(),
                    "words" to DictationCleanup.targets(settings.words).joinToString("\n")), null, 15_000)
            }
            val found = json?.optJSONArray("lessons") ?: return@launch
            if (found.length() > 0 && phase == Phase.IDLE) {
                lessons.clear(); lessons += lessonsFrom(found)
                note = "You changed a word it misheard. Remember it?"
            }
        }
    }

    private fun lessonsFrom(found: org.json.JSONArray?): List<Lesson> = (0 until (found?.length() ?: 0)).map {
        val o = found!!.getJSONObject(it)
        Lesson(o.optString("kind"), o.optString("heard"), o.optString("word"), o.optBoolean("everywhere"), o.optString("rule"))
    }

    /** Fix: listen to what went wrong with what is in the box now, your own edits included. */
    fun fix() {
        if (phase != Phase.IDLE) return
        val text = region()?.first
        Log.i(TAG, "Fix tapped: ${text?.length ?: -1} characters in the box, phase $phase")
        if (text.isNullOrBlank()) { canFix = false; note = "Nothing in this box to fix."; return }
        lessons.clear(); pasteText = null
        fixing = true
        talk()
        if (phase != Phase.LISTENING) { fixing = false; Log.i(TAG, "Fix: the microphone didn't start") }
    }

    /** Puts back the text from before the last fix. */
    fun undoFix() {
        val ic = currentInputConnection ?: return
        val (original, fixed) = memory.undo ?: return
        if (ic.getTextBeforeCursor(fixed.length, 0)?.toString() == fixed) {
            ic.beginBatchEdit(); ic.deleteSurroundingText(fixed.length, 0); ic.commitText(original, 1); ic.endBatchEdit()
            memory.settled(original.trim(), System.currentTimeMillis())
            note = ""
        } else {
            note = "The text has changed since, so it can't be undone here."
        }
        memory.undo = null; canUndoFix = false; lessons.clear()
    }

    /** Types the fix that couldn't be swapped in, where the cursor is now. */
    fun paste() {
        val t = pasteText ?: return
        currentInputConnection?.commitText(t, 1)
        pasteText = null; note = ""
    }

    /** Keeps what the last Fix suggested: a word for the word list, or a rule for how you like your text. */
    fun saveLesson(l: Lesson) {
        l.save(settings)
        lessons.remove(l)
        note = "Saved. You can change it in Turnwise › Settings › Dictation keyboard."
    }

    /** After Fix: what you said about the text goes to the server with your voice. */
    private fun finishFix(pcm: ByteArray, r: PhoneRecognizer, ctx: DictationContext, style: String, g: Int) {
        scope.launch {
            val heard = r.finish()             // the phone's own words: used if the server's GPU is taken
            runFix(heard, pcm, ctx, style, g, spoken = false)
        }
    }

    /** Sends the text and the instruction to the server; swaps the corrected text in where it was. */
    private suspend fun runFix(feedback: String, pcm: ByteArray?, ctx: DictationContext, style: String, g: Int, spoken: Boolean) {
        val (original, b, a) = region() ?: Triple("", 0, 0)
        fixingWork = true
        run {
            val heard = feedback
            val json = if (original.isBlank()) null else withContext(Dispatchers.IO) {
                post("/api/dictate/fix", listOf("text" to original.trim(), "feedback" to heard, "lang" to settings.language, "style" to style,
                    "field" to ctx.field, "words" to DictationCleanup.targets(settings.words).joinToString("\n"),
                    "rules" to settings.rules.joinToString("\n")), pcm, 120_000)   // the server may wake the LLM box first
            }
            fixingWork = false
            if (g != generation) return
            phase = Phase.IDLE
            live = ""
            val fixed = json?.optString("text").orEmpty()
            if (fixed.isBlank()) {
                if (spoken) {
                    // Couldn't do the edit: type the words after all, so nothing you said is lost.
                    currentInputConnection?.commitText((if (original.isBlank() || original.endsWith(" ")) "" else " ") + feedback, 1)
                    note = "Couldn't make that change, so it's typed as you said it."
                } else note = "Couldn't fix it: Turnwise AI didn't answer within two minutes. Try again later."
                return
            }
            Log.i(TAG, "fix: ${json?.optString("feedback")} -> $fixed")
            val replacement = FixRegion.fit(original, fixed)
            val ic = currentInputConnection
            // Swap it in only if the text is still what was sent, so nothing typed meanwhile is lost.
            val same = region()?.let { it.first == original && it.second == b && it.third == a } == true
            var done = false
            if (shown && ic != null && same) {
                ic.beginBatchEdit()
                ic.deleteSurroundingText(b, a)
                ic.commitText(replacement, 1)
                ic.endBatchEdit()
                done = ic.getTextBeforeCursor(replacement.length, 0)?.toString() == replacement
            }
            if (done) {
                memory.settled(replacement.trim(), System.currentTimeMillis())
                memory.undo = original to replacement
                canUndoFix = true
                lastInserted = ""
                window.window?.decorView?.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                note = if (spoken) "Changed as you said. Undo fix puts it back." else "Fixed"
            } else {
                // This app wouldn't take it: keep it for the Paste button (and the clipboard).
                pasteText = fixed.trim()
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("Fixed text", fixed.trim()))
                note = "Couldn't swap it in here. Clear the box, then tap Paste."
            }
            lessons.clear(); lessons += lessonsFrom(json?.optJSONArray("lessons"))
        }
    }

    fun cancel() {
        generation++
        fixing = false; fixingWork = false
        autoStop?.cancel()
        pieceTick?.cancel(); pieces = null      // the server forgets an unfinished session by itself
        capture?.stop(); capture = null
        recog?.cancel(); recog = null
        phase = Phase.IDLE; live = ""; level = 0f
    }

    fun deleteBackward() {
        lastInserted = ""
        val ic = currentInputConnection ?: return
        val selected = ic.getSelectedText(0)
        if (!selected.isNullOrEmpty()) ic.commitText("", 1) else ic.deleteSurroundingText(1, 0)
    }

    fun enter() {
        lastInserted = ""
        val info = currentInputEditorInfo
        val action = (info?.imeOptions ?: 0) and EditorInfo.IME_MASK_ACTION
        val multiLine = ((info?.inputType ?: 0) and EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE) != 0
        if (!multiLine && action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
            currentInputConnection?.performEditorAction(action)
            memory.clear(); canUndoFix = false; pasteText = null; lessons.clear()     // sent or searched: that message is done
        } else {
            currentInputConnection?.commitText("\n", 1)
        }
    }

    fun nextKeyboard() { switchToNextInputMethod(false) }

    /** Back to the keyboard used before this one, or Android's keyboard list if there was none. */
    fun otherKeyboard() {
        if (!switchToPreviousInputMethod()) {
            (getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).showInputMethodPicker()
        }
    }

    /**
     * The writing style for this dictation. "Match the app" (Android's default, like Wispr Flow) is casual in
     * chats with friends, formal in email, and clean (your own words) everywhere else.
     */
    private fun styleFor(ctx: DictationContext): String {
        if (settings.style != "auto") return settings.style
        return when (AppKind.of(currentInputEditorInfo?.packageName)) {
            AppKind.CHAT -> "casual"
            AppKind.EMAIL -> "formal"
            else -> "clean"
        }
    }

    /** What the field tells a keyboard: the text before the cursor, and what kind of field it is. */
    private fun context(): DictationContext {
        val info = currentInputEditorInfo
        val type = info?.inputType ?: 0
        val variation = type and EditorInfo.TYPE_MASK_VARIATION
        val action = (info?.imeOptions ?: 0) and EditorInfo.IME_MASK_ACTION
        val field = DictationCleanup.field(
            email = variation == EditorInfo.TYPE_TEXT_VARIATION_EMAIL_ADDRESS || variation == EditorInfo.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
            url = variation == EditorInfo.TYPE_TEXT_VARIATION_URI,
            search = action == EditorInfo.IME_ACTION_SEARCH || action == EditorInfo.IME_ACTION_GO,
            send = action == EditorInfo.IME_ACTION_SEND,
        )
        val before = currentInputConnection?.getTextBeforeCursor(400, 0)?.toString().orEmpty()
        // Android says which app the field belongs to; name it, so the server can match the tone.
        val app = AppKind.label(info?.packageName)
        return DictationContext(before, if (app != null && field in setOf("message", "text")) "$field in $app" else field)
    }

    // MARK: pieces

    /**
     * One dictation sent to the server in pieces, cut at pauses while you talk (docs/specs/dictation-endpoint.md,
     * "In pieces"), so after ✓ only the last few seconds are left to transcribe and tidy. Sent one at a time, in order.
     */
    private inner class Pieces(val ctx: DictationContext, val style: String) {
        val id = java.util.UUID.randomUUID().toString()
        var index = 0
        private var sent = 0                    // bytes of audio already sent
        private var measured = 0                // bytes whose loudness is in [rms]
        private val rms = ArrayList<Float>()
        @Volatile private var failed = false
        private var last: kotlinx.coroutines.Job? = null

        /** Every half second while listening: sends a piece if the shared rule says to cut. */
        fun check(c: MicCapture) {
            val have = c.size() / DictationPieces.FRAME_BYTES * DictationPieces.FRAME_BYTES
            if (have > measured) {
                DictationPieces.frames(c.copy(measured, have), 0, have - measured).forEach { rms.add(it) }
                measured = have
            }
            val cut = DictationPieces.cut(rms.toFloatArray(), sent / DictationPieces.FRAME_BYTES) ?: return
            val audio = c.copy(sent, cut * DictationPieces.FRAME_BYTES)
            sent = cut * DictationPieces.FRAME_BYTES
            val i = index++
            val before = last
            last = scope.launch(Dispatchers.IO) {
                before?.join()
                if (failed) return@launch
                val fields = mutableListOf("session" to id, "index" to "$i", "lang" to settings.language, "style" to style,
                    "field" to ctx.field, "before" to ctx.before, "words" to DictationCleanup.targets(settings.words).joinToString("\n"),
                    "rules" to settings.rules.joinToString("\n"))
                val ok = post("/api/dictate/piece", fields, audio, 10_000)?.optBoolean("ok") == true
                Log.i(TAG, "piece $i: ${audio.size / 32} ms, ${if (ok) "sent" else "failed"}")
                if (!ok) failed = true
            }
        }

        /** After ✓: the rest of the audio. -> the whole text, or null to send it whole instead. */
        suspend fun finish(pcm: ByteArray): String? {
            last?.join()
            if (failed) return null
            val rest = pcm.copyOfRange(minOf(sent, pcm.size), pcm.size)
            val json = post("/api/dictate/finish", listOf("session" to id, "index" to "$index"), rest,
                minOf(30_000, 10_000 + rest.size / 32 / 2)) ?: return null
            Log.i(TAG, "server heard: ${json.optString("raw")}")
            Log.i(TAG, "server wrote in ${json.optInt("pieces")} pieces: ${json.optString("text")} (${json.optInt("ms")} ms after ✓)")
            saidEdit = json.optBoolean("edit")
            return json.optString("text").ifBlank { null }
        }
    }

    /** A multipart POST with a WAV file; the JSON answer, or null for anything but 200. */
    private fun post(path: String, fields: List<Pair<String, String>>, pcm: ByteArray?, timeout: Int): JSONObject? {
        val base = settings.turnwiseUrl.trimEnd('/')
        if (!base.startsWith("http")) return null
        val boundary = "turnwise-" + System.nanoTime()
        val body = ByteArrayOutputStream()
        fun w(s: String) = body.write(s.toByteArray())
        for ((k, v) in fields) if (v.isNotEmpty()) w("--$boundary\r\nContent-Disposition: form-data; name=\"$k\"\r\n\r\n$v\r\n")
        if (pcm != null) {
            w("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"dictation.wav\"\r\nContent-Type: audio/wav\r\n\r\n")
            body.write(wav(pcm))
            w("\r\n")
        }
        w("--$boundary--\r\n")
        return try {
            val c = URL("$base$path").openConnection() as HttpURLConnection
            c.requestMethod = "POST"; c.connectTimeout = 3000; c.readTimeout = timeout; c.doOutput = true
            c.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            c.outputStream.use { it.write(body.toByteArray()) }
            if (c.responseCode == 200) JSONObject(c.inputStream.bufferedReader().readText())
            else { Log.i(TAG, "$path answered ${c.responseCode}"); null }
        } catch (e: IOException) {
            Log.i(TAG, "$path: $e"); null
        }
    }

    // MARK: server

    /** Loads the server's speech model and wakes its language model before the first words arrive. */
    private fun warm() {
        if (System.currentTimeMillis() - lastWarm < 60_000) return
        lastWarm = System.currentTimeMillis()
        val base = settings.turnwiseUrl.trimEnd('/')
        scope.launch(Dispatchers.IO) {
            runCatching {
                val c = URL("$base/api/dictate/warm").openConnection() as HttpURLConnection
                c.requestMethod = "POST"; c.connectTimeout = 4000; c.readTimeout = 4000
                c.responseCode; c.disconnect()
            }
        }
    }

    /**
     * Sends the utterance to the server; null if it is away, busy, or too slow. "Warming" (503: its speech model
     * had gone idle and is loading) is asked again every 1.5 s for up to 9 s, since the server's text is much better.
     */
    private fun server(pcm: ByteArray, ctx: DictationContext, style: String): String? {
        val base = settings.turnwiseUrl.trimEnd('/')
        if (!base.startsWith("http")) return null
        val boundary = "turnwise-" + System.nanoTime()
        val body = ByteArrayOutputStream()
        fun w(s: String) = body.write(s.toByteArray())
        fun field(name: String, value: String) = w("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n")
        field("lang", settings.language)
        field("style", style)
        field("field", ctx.field)
        if (ctx.before.isNotEmpty()) field("before", ctx.before)
        val words = DictationCleanup.targets(settings.words)
        if (words.isNotEmpty()) field("words", words.joinToString("\n"))
        if (settings.rules.isNotEmpty()) field("rules", settings.rules.joinToString("\n"))
        w("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"dictation.wav\"\r\nContent-Type: audio/wav\r\n\r\n")
        body.write(wav(pcm))
        w("\r\n--$boundary--\r\n")
        val until = System.currentTimeMillis() + 9_000
        while (true) {
            try {
                val c = URL("$base/api/dictate").openConnection() as HttpURLConnection
                // 8 s, plus half a second per second of speech, at most 30 s: the server's clean-up writes the whole
                // text out again, about 15 s for a 40 s email draft. Same as the iPhone.
                c.requestMethod = "POST"; c.connectTimeout = 3000; c.doOutput = true
                c.readTimeout = minOf(30_000, 8_000 + pcm.size / 32 / 2)
                c.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                c.outputStream.use { it.write(body.toByteArray()) }
                val code = c.responseCode
                if (code == 200) return JSONObject(c.inputStream.bufferedReader().readText()).let {
                    Log.i(TAG, "server heard: ${it.optString("raw")}")
                    Log.i(TAG, "server wrote: ${it.optString("text")} (${it.optInt("ms")} ms)")
                    saidEdit = it.optBoolean("edit")
                    it.optString("text").ifBlank { null }
                }
                Log.i(TAG, "server answered $code")
                if (code != 503 || System.currentTimeMillis() + 1500 > until) return null
            } catch (e: IOException) {
                Log.i(TAG, "server: $e"); return null
            }
            Thread.sleep(1500)
        }
    }
}

/** Which kind of app a field is in, from its package name, for "Match the app". */
private enum class AppKind {
    CHAT, EMAIL, WORK, OTHER;

    companion object {
        private val names = mapOf(
            "com.whatsapp" to ("WhatsApp" to CHAT), "com.whatsapp.w4b" to ("WhatsApp" to CHAT),
            "org.telegram.messenger" to ("Telegram" to CHAT), "org.thoughtcrime.securesms" to ("Signal" to CHAT),
            "com.google.android.apps.messaging" to ("Messages" to CHAT), "com.samsung.android.messaging" to ("Messages" to CHAT),
            "com.instagram.android" to ("Instagram" to CHAT), "com.facebook.orca" to ("Messenger" to CHAT),
            "com.discord" to ("Discord" to CHAT),
            "com.google.android.gm" to ("Gmail" to EMAIL), "com.microsoft.office.outlook" to ("Outlook" to EMAIL),
            "com.samsung.android.email.provider" to ("Email" to EMAIL),
            "com.Slack" to ("Slack" to WORK), "com.microsoft.teams" to ("Teams" to WORK),
            "com.google.android.apps.dynamite" to ("Google Chat" to WORK), "com.linkedin.android" to ("LinkedIn" to WORK),
        )
        fun of(pkg: String?): AppKind = names[pkg]?.second ?: OTHER
        fun label(pkg: String?): String? = names[pkg]?.first
    }
}

/** 16 kHz mono 16-bit samples as a WAV file. */
private fun wav(pcm: ByteArray): ByteArray {
    val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
    h.put("RIFF".toByteArray()).putInt(36 + pcm.size).put("WAVE".toByteArray())
    h.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(16000).putInt(32000).putShort(2).putShort(16)
    h.put("data".toByteArray()).putInt(pcm.size)
    return h.array() + pcm
}

/** Speech loudness, 0 to 1, for the waveform. */
private fun loudness(pcm: ByteArray, n: Int): Float {
    var sum = 0.0
    var count = 0
    var i = 0
    while (i + 1 < n) {
        val s = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xff)).toShort() / 32768.0
        sum += s * s; count++; i += 2
    }
    if (count == 0) return 0f
    val db = 20 * log10(sqrt(sum / count).coerceAtLeast(1e-6))
    return ((db + 62) / 38).toFloat().coerceIn(0f, 1f)
}

/**
 * One utterance from the microphone: Listen's, while it records, or one opened just for this.
 * [onAudio] is called on the audio thread with each piece of 16 kHz mono 16-bit sound.
 */
private class MicCapture(private val onAudio: (ByteArray, Int) -> Unit) {
    private val lock = Any()
    private var pcm = ByteArray(16000 * 2 * 30)
    private var size = 0
    private var rec: AudioRecord? = null
    @Volatile private var running = false
    private var borrowed = false

    private fun add(b: ByteArray, n: Int) {
        synchronized(lock) {
            if (size + n > pcm.size) pcm = pcm.copyOf(maxOf(pcm.size * 2, size + n))
            System.arraycopy(b, 0, pcm, size, n)
            size += n
        }
        onAudio(b, n)
    }

    @Throws(IOException::class)
    fun start() {
        running = true
        if (RecordingEngine.live) {
            borrowed = true
            RecordingEngine.tap = { b, n -> if (running) add(b, n) }
            return
        }
        val min = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val r = try {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min * 4, 32000))
        } catch (e: SecurityException) { throw IOException("microphone not allowed") }
        if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); throw IOException("couldn't open it") }
        r.startRecording()
        rec = r
        Thread({
            val buf = ByteArray(3200)                    // 100 ms
            while (running) {
                val n = r.read(buf, 0, buf.size)
                if (n > 0) add(buf, n) else if (n < 0) break
            }
        }, "dictation-mic").start()
    }

    /** Stops listening and returns everything heard. */
    fun stop(): ByteArray {
        running = false
        if (borrowed) RecordingEngine.tap = null
        rec?.let { runCatching { it.stop() }; it.release() }
        rec = null
        return synchronized(lock) { pcm.copyOf(size) }
    }

    /** How many bytes have been heard so far. */
    fun size() = synchronized(lock) { size }

    /** A copy of the bytes from [from] to [to] (each clamped to what has been heard). */
    fun copy(from: Int, to: Int): ByteArray = synchronized(lock) { pcm.copyOfRange(minOf(from, size), minOf(to, size)) }
}

/**
 * Android's speech recogniser, fed our own audio through a pipe so it shares the microphone with Listen and
 * with the server path. Prefers the recogniser that runs on the phone. Text comes in segments; [finish]
 * closes the audio and waits for the last of it.
 */
private class PhoneRecognizer(
    private val context: Context,
    private val language: String,
    private val words: List<String>,
    private val onFailed: (String) -> Unit,
    private val onHeard: (String) -> Unit,
) {
    private var sr: SpeechRecognizer? = null
    @Volatile private var out: OutputStream? = null
    /** Set once the audio has ended: from then on a finished recogniser means the end, not a pause. */
    @Volatile private var finishing = false
    private var onDevice = false
    private val done = StringBuilder()
    private var latest = ""
    private val ended = CompletableDeferred<Unit>()
    /** Why there is no text, when the recogniser said so. */
    var problem: String? = null

    fun start() {
        if (Build.VERSION.SDK_INT < 33) { problem = "This phone's speech recogniser needs Android 13 or newer"; ended.complete(Unit); return }
        onDevice = SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        begin()
    }

    /** One recogniser run. It may stop at a pause in speech; while you're still talking, [stopped] starts another. */
    private fun begin() {
        sr?.destroy()
        val r = if (onDevice) SpeechRecognizer.createOnDeviceSpeechRecognizer(context) else SpeechRecognizer.createSpeechRecognizer(context)
        sr = r
        val (read, write) = ParcelFileDescriptor.createPipe()
        out = ParcelFileDescriptor.AutoCloseOutputStream(write)
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_ENABLE_FORMATTING, RecognizerIntent.FORMATTING_OPTIMIZE_QUALITY)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, read)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16000)
            // Keep going through pauses until the audio ends, instead of stopping at the first breath.
            putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
            if (words.isNotEmpty()) putExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, ArrayList(words))
        }
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onPartialResults(b: Bundle?) {
                latest = best(b)
                onHeard(join(done.toString(), latest))
            }
            override fun onSegmentResults(b: Bundle) { Log.i(TAG, "segment: ${best(b)}"); append(best(b)) }
            override fun onResults(b: Bundle?) { Log.i(TAG, "results: ${best(b)}"); append(best(b)); stopped() }
            override fun onEndOfSegmentedSession() { Log.i(TAG, "end of session"); stopped() }
            override fun onError(error: Int) {
                Log.i(TAG, "recogniser error $error (on device: $onDevice)")
                if (done.isEmpty() && latest.isEmpty()) problem = when (error) {
                    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                        "This phone's speech for $language isn't downloaded yet. Try again in a minute, or use Turnwise AI"
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> null
                    else -> "The phone's speech recogniser stopped (error $error)"
                }
                // A pause with nothing recognised, while you're still talking: listen on.
                if (!finishing && (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)) { begin(); return }
                if (error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED || error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE) download(r)
                val wasOpen = out != null
                ended.complete(Unit)
                // Failing while the audio is still coming means nothing more will be heard.
                if (wasOpen && problem != null) onFailed(problem!!)
            }
        })
        r.startListening(intent)
    }

    /** The recogniser finished: the end if the audio has ended, otherwise just a pause, so listen on. */
    private fun stopped() {
        Log.i(TAG, "recogniser stopped, finishing=$finishing")
        if (finishing || ended.isCompleted) ended.complete(Unit) else begin()
    }

    private fun best(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
    private fun join(a: String, b: String) = listOf(a, b).filter { it.isNotBlank() }.joinToString(" ")
    private fun append(s: String) {
        if (s.isNotBlank()) { if (done.isNotEmpty()) done.append(' '); done.append(s.trim()) }
        latest = ""
        onHeard(done.toString())
    }

    /** Asks the phone to fetch the speech model for this language, for next time. */
    private fun download(r: SpeechRecognizer) {
        if (Build.VERSION.SDK_INT < 33) return
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
        runCatching {
            r.checkRecognitionSupport(i, context.mainExecutor, object : RecognitionSupportCallback {
                override fun onSupportResult(s: RecognitionSupport) {
                    if (language !in s.installedOnDeviceLanguages && language in s.supportedOnDeviceLanguages) r.triggerModelDownload(i)
                }
                override fun onError(error: Int) {}
            })
        }
    }

    /** Called on the audio thread. */
    fun feed(b: ByteArray, n: Int) {
        try { out?.write(b, 0, n) } catch (_: IOException) { out = null }
    }

    /** Ends the audio and returns all the text, waiting at most a few seconds for the last words. */
    suspend fun finish(): String {
        finishing = true
        withContext(Dispatchers.IO) { runCatching { out?.close() }; out = null }
        withTimeoutOrNull(5000) { ended.await() }
        val text = join(done.toString(), latest)
        sr?.destroy(); sr = null
        return text
    }

    fun cancel() {
        finishing = true
        runCatching { out?.close() }; out = null
        sr?.cancel(); sr?.destroy(); sr = null
        ended.complete(Unit)
    }
}

// MARK: the look

@Composable
private fun KeyboardUi(ime: DictationIme) {
    val dark = isSystemInDarkTheme()
    val bg = if (dark) Color(0xFF1C1C1E) else Color(0xFFE3E4E8)
    val key = if (dark) Color(0xFF3A3A3C) else Color.White
    val ink = if (dark) Color.White else Color.Black
    val faint = if (dark) Color(0xFF9A9AA0) else Color(0xFF6B6B70)
    val view = androidx.compose.ui.platform.LocalView.current
    var origin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    Box(
        Modifier.fillMaxWidth().height(272.dp).background(bg)
            .onGloballyPositioned { origin = it.positionInRoot() }
            // Tap to talk: talk until ✓. Hold it: talk while held, let go to finish (push to talk). Watched
            // here, not on the button, because the button gives way to the listening view as soon as it's pressed.
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    if (ime.phase != DictationIme.Phase.IDLE || !ime.pill.contains(down.position + origin)) return@awaitEachGesture
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    ime.talk()
                    val t0 = System.currentTimeMillis()
                    waitForUpOrCancellation(PointerEventPass.Initial)
                    if (System.currentTimeMillis() - t0 > 600 && ime.phase == DictationIme.Phase.LISTENING) {
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        ime.done()
                    }
                }
            },
    ) {
        if (ime.phase == DictationIme.Phase.IDLE) Idle(ime, key, ink, faint) else Listening(ime, key, ink, faint)
    }
}

@Composable
private fun Idle(ime: DictationIme, key: Color, ink: Color, faint: Color) {
    val view = androidx.compose.ui.platform.LocalView.current
    Column(Modifier.fillMaxWidth().fillMaxHeight()) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                if (ime.lastInserted.isNotEmpty()) {
                    // Wispr-style: one tap takes the whole dictation back out.
                    Text(
                        "Undo", color = ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(end = 8.dp).clip(RoundedCornerShape(50)).background(key)
                            .clickable { view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); ime.undo() }
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                    )
                }
                if (ime.canUndoFix) {
                    Text(
                        "Undo fix", color = ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(end = 8.dp).clip(RoundedCornerShape(50)).background(key)
                            .clickable { view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); ime.undoFix() }
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                    )
                }
                if (ime.pasteText != null) {
                    Text(
                        "Paste", color = ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(end = 8.dp).clip(RoundedCornerShape(50)).background(key)
                            .clickable { view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); ime.paste() }
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                    )
                }
                if (ime.canFix && !ime.canUndoFix && ime.pasteText == null && !ime.secure) {
                    // Say what it got wrong in this message; it corrects all of it and can learn from it.
                    Text(
                        "Fix", color = ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(end = 8.dp).clip(RoundedCornerShape(50)).background(key)
                            .clickable { view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); ime.fix() }
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                    )
                }
                Text(
                    ime.note.ifEmpty { if (ime.lastInserted.isNotEmpty() || ime.canFix || ime.secure) "" else "Tap to talk, then ✓ when you're done" },
                    color = faint, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            if (!ime.secure) { EngineBadge(ime.engine, key, faint); Spacer(Modifier.width(8.dp)) }
            RoundKey(Icons.AutoMirrored.Rounded.Backspace, "Delete", key, ink, repeats = true) { ime.deleteBackward() }
            RoundKey(Icons.AutoMirrored.Rounded.KeyboardReturn, "Return", key, ink) { ime.enter() }
        }
        if (ime.lessons.isNotEmpty()) {
            // What the Fix suggested remembering: tap one to keep it, or just carry on.
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (l in ime.lessons.toList()) {
                    Text(
                        l.label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                        modifier = Modifier.clip(RoundedCornerShape(50)).background(Color(0xFF3378F5))
                            .clickable { view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); ime.saveLesson(l) }
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                    )
                }
                Text(
                    "Not now", color = ink, fontSize = 13.sp, maxLines = 1,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(key).clickable { ime.lessons.clear() }
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                )
            }
        }
        Spacer(Modifier.weight(1f))
        if (ime.secure) {
            ime.pill = androidx.compose.ui.geometry.Rect.Zero
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("This is a password box. Type it with your other keyboard,\nso nobody nearby hears it.", color = faint, fontSize = 14.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                Spacer(Modifier.height(14.dp))
                Text(
                    "Switch keyboard", color = if (ink == Color.White) Color.Black else Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(ink).clickable { ime.otherKeyboard() }
                        .padding(horizontal = 26.dp, vertical = 12.dp),
                )
            }
            Spacer(Modifier.weight(1.4f))
            return@Column
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Cat("ramona", "sit", Modifier.size(width = 64.dp, height = 70.dp))
            Spacer(Modifier.width(12.dp))
            Row(
                Modifier.shadow(6.dp, RoundedCornerShape(50)).clip(RoundedCornerShape(50)).background(ink)
                    // The press itself is handled by KeyboardUi, which outlives this button (see there).
                    .onGloballyPositioned { ime.pill = it.boundsInRoot() }
                    .size(width = 200.dp, height = 58.dp),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.GraphicEq, null, tint = Green, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(10.dp))
                Text("Tap to talk", color = if (ink == Color.White) Color.Black else Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.width(12.dp))
            Cat("frito", "sit", Modifier.size(width = 64.dp, height = 78.dp))
        }
        Spacer(Modifier.weight(1.4f))
    }
}

/**
 * Which recogniser writes the text: blue for Turnwise AI (the server), green for this phone, orange when
 * Turnwise couldn't be reached and the phone stepped in. The same colours and words as the iPhone keyboard.
 */
@Composable
private fun EngineBadge(engine: String, key: Color, faint: Color, modifier: Modifier = Modifier) {
    val (dot, label) = when (engine) {
        "server" -> Color(0xFF3378F5) to "Turnwise AI"
        "fallback" -> Color(0xFFFF9500) to "On this phone (couldn't reach Turnwise)"
        else -> Green to "On this phone"
    }
    Row(
        modifier.clip(RoundedCornerShape(50)).background(key.copy(alpha = 0.7f)).padding(horizontal = 10.dp, vertical = 5.dp)
            .semantics(mergeDescendants = true) { contentDescription = "Transcribing with $label" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
        Spacer(Modifier.width(6.dp))
        Text(label, color = faint, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun Listening(ime: DictationIme, key: Color, ink: Color, faint: Color) {
    val view = androidx.compose.ui.platform.LocalView.current
    val working = ime.phase == DictationIme.Phase.WORKING
    Column(Modifier.fillMaxWidth().fillMaxHeight()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp)) {
            RoundKey(Icons.Rounded.Close, "Cancel", key, ink) { view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); ime.cancel() }
            Spacer(Modifier.weight(1f))
            EngineBadge(ime.engine, key, faint, Modifier.align(Alignment.CenterVertically))
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(ink)
                    .clickable(enabled = !working) { view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); ime.done() },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.Check, "Done", tint = if (ink == Color.White) Color.Black else Color.White) }
        }
        Row(Modifier.fillMaxWidth().weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Cat("ramona", if (working) "think" else "alert", Modifier.size(width = 70.dp, height = 84.dp))
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Waveform(ime.level, working, Modifier.size(width = 150.dp, height = 48.dp).clickable(enabled = !working) { ime.done() })
                Spacer(Modifier.height(8.dp))
                var now by remember { mutableStateOf(System.currentTimeMillis()) }
                LaunchedEffect(working) { while (true) { now = System.currentTimeMillis(); delay(250) } }
                val secs = ((now - ime.startedAt) / 1000).coerceAtLeast(0)
                Text(
                    when {
                        !working && ime.fixing -> "Say what's wrong  ${secs / 60}:${(secs % 60).toString().padStart(2, '0')}"
                        !working -> "Listening  ${secs / 60}:${(secs % 60).toString().padStart(2, '0')}"
                        ime.fixingWork && now - ime.workingSince > 8000 -> "Waking Turnwise AI, up to a minute…"
                        ime.fixing || ime.fixingWork -> "Fixing it"
                        now - ime.workingSince > 4000 -> "Taking longer than usual…"
                        else -> "Writing it down"
                    },
                    color = faint, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                )
            }
            Cat("frito", if (working) "think" else "alert", Modifier.size(width = 70.dp, height = 84.dp))
        }
        // What it heard so far, grey and only here: the text field gets the cleaned text after ✓.
        Text(
            ime.live.ifEmpty { " " }, Modifier.fillMaxWidth().padding(horizontal = 48.dp).padding(bottom = 30.dp).heightIn(min = 36.dp),
            color = faint.copy(alpha = 0.85f), fontSize = 13.sp, fontStyle = FontStyle.Italic, textAlign = TextAlign.Center,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Thirteen green bars that follow your voice; grey ripples while the text is being written. */
@Composable
private fun Waveform(level: Float, working: Boolean, modifier: Modifier) {
    val t = rememberInfiniteTransition(label = "wave")
    val phase by t.animateFloat(0f, 6.283f, infiniteRepeatable(tween(1200, easing = LinearEasing), RepeatMode.Restart), label = "phase")
    val shape = remember { List(13) { 0.55f + Random.nextFloat() * 0.45f } }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        shape.forEachIndexed { i, s ->
            val center = 1f - kotlin.math.abs(i - 6) / 8f
            val h = if (working) 0.25f + 0.2f * (1 + kotlin.math.sin(phase - i * 0.5f)) else (0.12f + level * s * center * 1.6f).coerceIn(0.12f, 1f)
            Box(Modifier.width(6.dp).fillMaxHeight(h).clip(RoundedCornerShape(3.dp)).background(if (working) Color(0xFF9A9AA0) else Green))
        }
    }
}

/** A small round key, like the iPhone keyboard's; [repeats] keeps going while held (delete). */
@Composable
private fun RoundKey(icon: ImageVector, label: String, fill: Color, ink: Color, repeats: Boolean = false, action: () -> Unit) {
    val view = androidx.compose.ui.platform.LocalView.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    Surface(
        shape = CircleShape, color = fill, shadowElevation = 1.dp,
        modifier = Modifier.padding(start = 8.dp).size(42.dp).pointerInput(repeats) {
            detectTapGestures(onPress = {
                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                action()
                val held = if (repeats) scope.launch { delay(450); while (true) { action(); delay(70) } } else null
                tryAwaitRelease()
                held?.cancel()
            })
        },
    ) { Box(contentAlignment = Alignment.Center) { Icon(icon, label, tint = ink, modifier = Modifier.size(20.dp)) } }
}

/** One of the two cats, blinking now and then. */
@Composable
private fun Cat(name: String, pose: String, modifier: Modifier) {
    val context = LocalContext.current
    var blink by remember { mutableStateOf(false) }
    LaunchedEffect(name, pose) {
        while (true) { delay(2500L + Random.nextLong(3500)); blink = true; delay(160); blink = false }
    }
    val img = catImage(context, "${name}_$pose" + if (blink) "_blink" else "") ?: catImage(context, "${name}_$pose")
    if (img != null) Image(img, null, modifier)
}

private val cats = HashMap<String, ImageBitmap?>()
private fun catImage(context: Context, file: String): ImageBitmap? = cats.getOrPut(file) {
    runCatching { context.assets.open("cats/$file.png").use { BitmapFactory.decodeStream(it)?.asImageBitmap() } }.getOrNull()
}
