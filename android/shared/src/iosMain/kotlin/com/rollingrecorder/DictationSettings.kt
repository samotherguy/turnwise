package com.rollingrecorder

import androidx.compose.ui.unit.dp
import platform.Foundation.NSUserDefaults

/** Where dictation from the Turnwise keyboard is transcribed, read by the Swift side (Dictation.swift). */
object DictationSettings : DictationPrefs {
    private val d get() = NSUserDefaults.standardUserDefaults

    /** "device" (the default): Apple's on-device recogniser. "server": your Turnwise server, falling back to the device. */
    override var engine: String
        get() = d.stringForKey("dictation_engine") ?: "device"
        set(v) = d.setObject(v, "dictation_engine")

    /** The on-device recogniser's language: "en-IN" or "hi-IN" (Hindi comes back in Latin letters). */
    override var language: String
        get() = d.stringForKey("dictation_language") ?: "en-IN"
        set(v) = d.setObject(v, "dictation_language")

    /** How the text is written: "clean" (the default, your own wording), "formal" or "casual". */
    override var style: String
        get() = d.stringForKey("dictation_style") ?: "clean"
        set(v) = d.setObject(v, "dictation_style")

    /** Names and terms to spell your way, as typed: one per line or separated by commas. */
    override var wordsText: String
        get() = d.stringForKey("dictation_words") ?: ""
        set(v) = d.setObject(v, "dictation_words")

    /** How you like your text, one rule per line; sent with every dictation. */
    override var rulesText: String
        get() = d.stringForKey("dictation_rules") ?: ""
        set(v) = d.setObject(v, "dictation_rules")

    /** Spoken shortcuts: "my calendar link = https://…". */
    override var snippetsText: String
        get() = d.stringForKey("dictation_snippets") ?: ""
        set(v) = d.setObject(v, "dictation_snippets")

    /** The last dictations, kept only on this phone. */
    override var historyText: String
        get() = d.stringForKey("dictation_history") ?: ""
        set(v) = d.setObject(v, "dictation_history")

    override val words: List<String> get() = wordsText.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }

    /** How long the microphone stays ready after you last dictate: 5, 60, or 0 for until you end it. */
    override var sessionMinutes: Int
        get() = if (d.objectForKey("dictation_session_minutes") == null) 60 else d.integerForKey("dictation_session_minutes").toInt()
        set(v) = d.setInteger(v.toLong(), "dictation_session_minutes")

    /** Set by the Swift side at launch: whether this phone can run Apple's on-device language model. */
    override val smartOnPhone: Boolean get() = d.boolForKey("dictation_smart_on_phone")
}


/** The iPhone's dictation settings panel. */
@androidx.compose.runtime.Composable
fun DictationPanel() = androidx.compose.foundation.layout.Column(
    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(16.dp),
) {
    DictationPanel(
    DictationSettings, sessions = true, snippets = true,
    setup = "To use it: Settings › General › Keyboard › Keyboards › Add New Keyboard › Turnwise, then turn on Allow Full Access " +
        "so the keyboard can talk to this app.",
    noSmart = " This $thisDevice can't run Apple's language model, so here only the basic clean-up applies; Turnwise AI does all of it.",
    )
    RecentDictations(DictationSettings)
}
