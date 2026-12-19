package com.rollingrecorder

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import platform.Foundation.NSUserDefaults

/** Where dictation from the Turnwise keyboard is transcribed, read by the Swift side (Dictation.swift). */
object DictationSettings {
    private val d get() = NSUserDefaults.standardUserDefaults

    /** "device" (the default): Apple's on-device recogniser. "server": your Turnwise server, falling back to the device. */
    var engine: String
        get() = d.stringForKey("dictation_engine") ?: "device"
        set(v) = d.setObject(v, "dictation_engine")

    /** The on-device recogniser's language: "en-IN" or "hi-IN" (Hindi comes back in Latin letters). */
    var language: String
        get() = d.stringForKey("dictation_language") ?: "en-IN"
        set(v) = d.setObject(v, "dictation_language")

    /** How the text is written: "clean" (the default, your own wording), "formal" or "casual". */
    var style: String
        get() = d.stringForKey("dictation_style") ?: "clean"
        set(v) = d.setObject(v, "dictation_style")

    /** Names and terms to spell your way, as typed: one per line or separated by commas. */
    var wordsText: String
        get() = d.stringForKey("dictation_words") ?: ""
        set(v) = d.setObject(v, "dictation_words")

    val words: List<String> get() = wordsText.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }

    /** How long the microphone stays ready after you last dictate: 5, 60, or 0 for until you end it. */
    var sessionMinutes: Int
        get() = if (d.objectForKey("dictation_session_minutes") == null) 60 else d.integerForKey("dictation_session_minutes").toInt()
        set(v) = d.setInteger(v.toLong(), "dictation_session_minutes")

    /** Set by the Swift side at launch: whether this phone can run Apple's on-device language model. */
    val smartOnPhone: Boolean get() = d.boolForKey("dictation_smart_on_phone")
}

@Composable
fun DictationPanel() {
    var engine by remember { mutableStateOf(DictationSettings.engine) }
    var language by remember { mutableStateOf(DictationSettings.language) }
    var style by remember { mutableStateOf(DictationSettings.style) }
    var words by remember { mutableStateOf(DictationSettings.wordsText) }
    var minutes by remember { mutableStateOf(DictationSettings.sessionMinutes) }
    Panel {
        SectionTitle("Dictation keyboard")
        Text("Transcribe on", style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("This phone", engine == "device") { engine = "device"; DictationSettings.engine = "device" }
            Pill("Server", engine == "server") { engine = "server"; DictationSettings.engine = "server" }
        }
        Text(
            if (engine == "server") "Your Turnwise server first, which handles Hinglish best. If it can't be reached in a few seconds, " +
                "this phone transcribes instead."
            else "Works offline and is instant. Best for plain English; mixed Hindi and English is less accurate.",
            style = MaterialTheme.typography.bodySmall,
        )
        Text("On this phone, listen for", style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("English (India)", language == "en-IN") { language = "en-IN"; DictationSettings.language = "en-IN" }
            Pill("Hindi", language == "hi-IN") { language = "hi-IN"; DictationSettings.language = "hi-IN" }
        }
        Text("Writing style", style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((key, label) in listOf("clean" to "Clean", "formal" to "Formal", "casual" to "Casual")) {
                Pill(label, style == key) { style = key; DictationSettings.style = key }
            }
        }
        Text(
            when (style) {
                "formal" -> "Polished, professional wording, for email and documents."
                "casual" -> "Relaxed, like a chat message."
                else -> "Your own words, without the ums, repeats and false starts. \"Four, no, five\" becomes \"5\"."
            } + when {
                engine == "server" -> ""
                DictationSettings.smartOnPhone -> ""
                else -> " This phone can't run Apple's language model, so here only the basic clean-up applies; the Server setting does all of it."
            },
            style = MaterialTheme.typography.bodySmall,
        )
        Text("Keep the microphone ready", style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((key, label) in listOf(5 to "5 min", 60 to "1 hour", 0 to "Until I end it")) {
                Pill(label, minutes == key) { minutes = key; DictationSettings.sessionMinutes = key }
            }
        }
        Text(
            "Counted from the last time you dictate. While it's ready the orange microphone dot stays on and you won't have to " +
                "open Turnwise; tap End on the keyboard to switch it off sooner. iOS can still close Turnwise now and then, " +
                "and then the keyboard opens it once more.",
            style = MaterialTheme.typography.bodySmall,
        )
        OutlinedTextField(
            words, { words = it; DictationSettings.wordsText = it },
            label = { Text("Words to spell your way") },
            placeholder = { Text("Names, places, jargon. One per line or comma-separated") },
            modifier = Modifier.fillMaxWidth(), minLines = 2,
        )
        Text(
            "Say \"new line\" or \"new paragraph\" to break lines, and \"scratch that\" to drop what you just said.",
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            "To use it: Settings › General › Keyboard › Keyboards › Add New Keyboard › Turnwise, then turn on Allow Full Access " +
                "so the keyboard can talk to this app.",
            style = MaterialTheme.typography.bodySmall, color = Mist,
        )
    }
}
