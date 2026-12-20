package com.rollingrecorder

import android.content.Context

/** User settings, persisted so they survive process death and reboots. */
class Settings(context: Context) : Prefs, DictationPrefs {
    private val prefs = context.applicationContext
        .getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val notes = context.applicationContext
        .getSharedPreferences("turnwise_notes", Context.MODE_PRIVATE)

    /** Length of the rolling window in hours (UI offers 1, 2, 4, 6 and 10). */
    var windowHours: Int
        get() = prefs.getInt("window_hours", 2)
        set(value) {
            prefs.edit().putInt("window_hours", value).apply()
        }

    /**
     * What the user wants: true after Start, false after Stop.
     * The service only ever runs (or comes back after being killed) while this is true.
     */
    var enabled: Boolean
        get() = prefs.getBoolean("enabled", false)
        set(value) {
            prefs.edit().putBoolean("enabled", value).commit()
        }

    /** Base address of the Turnwise server, e.g. https://host.tailnet.ts.net:8446 */
    override var turnwiseUrl: String
        get() = prefs.getString("turnwise_url", DEFAULT_TURNWISE_URL) ?: DEFAULT_TURNWISE_URL
        set(value) {
            prefs.edit().putString("turnwise_url", value).apply()
        }

    /** The waker phone's HTTPS address, e.g. https://waker.tailnet.ts.net:8491 */
    override var wakerUrl: String
        get() = prefs.getString("waker_url", DEFAULT_WAKER_URL) ?: DEFAULT_WAKER_URL
        set(value) {
            prefs.edit().putString("waker_url", value).apply()
        }

    override var onboarded: Boolean
        get() = prefs.getBoolean("onboarded", false)
        set(value) { prefs.edit().putBoolean("onboarded", value).apply() }

    /** Where Listen records: "phone" (this device's mic) or "cardputer" (the Cardputer on the network). */
    // The dictation keyboard (DictationIme), same keys as the iPhone's.
    override var engine: String
        get() = prefs.getString("dictation_engine", "device") ?: "device"
        set(value) { prefs.edit().putString("dictation_engine", value).apply() }
    override var language: String
        get() = prefs.getString("dictation_language", "en-IN") ?: "en-IN"
        set(value) { prefs.edit().putString("dictation_language", value).apply() }
    override var style: String
        get() = prefs.getString("dictation_style", "auto") ?: "auto"   // "Match the app", like Wispr Flow
        set(value) { prefs.edit().putString("dictation_style", value).apply() }
    override var historyText: String
        get() = prefs.getString("dictation_history", "") ?: ""
        set(value) { prefs.edit().putString("dictation_history", value).apply() }

    override var snippetsText: String
        get() = prefs.getString("dictation_snippets", "") ?: ""
        set(value) { prefs.edit().putString("dictation_snippets", value).apply() }

    override var rulesText: String
        get() = prefs.getString("dictation_rules", "") ?: ""
        set(value) { prefs.edit().putString("dictation_rules", value).apply() }

    override var wordsText: String
        get() = prefs.getString("dictation_words", "") ?: ""
        set(value) { prefs.edit().putString("dictation_words", value).apply() }
    /** Not used on Android: a keyboard here may use the microphone itself, so there are no sessions. */
    override var sessionMinutes: Int = 0
    override val smartOnPhone: Boolean get() = false

    /** "box" (today's path) or "phone" (everything on the device, nothing leaves it). */
    var transcribeOn: String
        get() = prefs.getString("transcribe_on", "box") ?: "box"
        set(value) { prefs.edit().putString("transcribe_on", value).apply() }

    /** "auto" (1.7B when memory allows), "light" (always the 0.6B) or "better" (always the 1.7B). */
    var asrQuality: String
        get() = prefs.getString("asr_quality", "auto") ?: "auto"
        set(value) { prefs.edit().putString("asr_quality", value).apply() }

    /** Where model files come from; blank means the box's /models/. */
    var modelsUrl: String
        get() = prefs.getString("models_url", "") ?: ""
        set(value) { prefs.edit().putString("models_url", value.trim().trimEnd('/')).apply() }

    /** Keep recording through calls via the accessibility route (experimental). */
    var callCapture: Boolean
        get() = prefs.getBoolean("call_capture", false)
        set(value) { prefs.edit().putBoolean("call_capture", value).apply() }

    var listenSource: String
        get() = prefs.getString("listen_source", "phone") ?: "phone"
        set(value) { prefs.edit().putString("listen_source", value).apply() }

    /** The Cardputer's base URL, e.g. http://192.168.1.50; blank = find it over mDNS. */
    var cardputerUrl: String
        get() = prefs.getString("cardputer_url", "") ?: ""
        set(value) { prefs.edit().putString("cardputer_url", value.trim().trimEnd('/')).apply() }

    /** Turnwise note id for a saved clip, keyed by its MediaStore id. */
    fun noteId(mediaId: Long): String? = notes.getString(mediaId.toString(), null)
    fun setNoteId(mediaId: Long, noteId: String) {
        notes.edit().putString(mediaId.toString(), noteId).apply()
    }

    val windowMs: Long get() = windowHours * 3_600_000L

    /** Start of a meeting being recorded from the buffer (wall-clock ms), or 0. */
    var recordMark: Long
        get() = prefs.getLong("record_mark", 0L)
        set(value) {
            prefs.edit().putLong("record_mark", value).apply()
        }

    /** Notes list grouping: "date" or "folder". */
    override var notesView: String
        get() = prefs.getString("notes_view", "date") ?: "date"
        set(value) {
            prefs.edit().putString("notes_view", value).apply()
        }

    companion object {
        const val DEFAULT_TURNWISE_URL = BuildConfig.TURNWISE_URL   // from local.properties at build time
        const val DEFAULT_WAKER_URL = BuildConfig.WAKER_URL
    }
}
