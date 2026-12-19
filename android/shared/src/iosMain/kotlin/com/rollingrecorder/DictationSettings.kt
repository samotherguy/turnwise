package com.rollingrecorder

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
}

@Composable
fun DictationPanel() {
    var engine by remember { mutableStateOf(DictationSettings.engine) }
    var language by remember { mutableStateOf(DictationSettings.language) }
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
        Text(
            "To use it: Settings › General › Keyboard › Keyboards › Add New Keyboard › Turnwise, then turn on Allow Full Access " +
                "so the keyboard can talk to this app.",
            style = MaterialTheme.typography.bodySmall, color = Mist,
        )
    }
}
