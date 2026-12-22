package com.rollingrecorder

import androidx.compose.foundation.clickable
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

/** Dictation settings both phones keep: SharedPreferences on Android, UserDefaults on iOS. */
interface DictationPrefs {
    /** "device" (the default): the phone's own recogniser. "server": your Turnwise server, falling back to the phone. */
    var engine: String
    /** The phone recogniser's language: "en-IN" or "hi-IN" (Hindi comes back in Latin letters). */
    var language: String
    /** How the text is written: "clean" (the default), "formal" or "casual". */
    var style: String
    /** Names and terms to spell your way, as typed: one per line or separated by commas. */
    var wordsText: String
    val words: List<String> get() = wordsText.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }
    /** How you like your text, one rule per line ("Keep 'gonna' as I say it."), sent with every dictation. Fix suggests them. */
    var rulesText: String
    val rules: List<String> get() = rulesText.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
    /** Spoken shortcuts, one per line: "my calendar link = https://…". Saying the first part types the second. */
    var snippetsText: String
    /** The last dictations, newest first, separated by U+001E; kept only on this phone. */
    var historyText: String
    val history: List<String> get() = historyText.split('\u001E').filter { it.isNotEmpty() }
    fun rememberDictation(text: String) {
        historyText = (listOf(text) + history.filter { it != text }).take(15).joinToString("\u001E")
    }
    /** iPhone only: how long the microphone stays ready after the last dictation (5, 60, or 0 for until ended). */
    var sessionMinutes: Int
    /** Whether this phone runs a language model for the full clean-up itself. */
    val smartOnPhone: Boolean
}

/** The dictation keyboard's settings. [sessions] shows the iPhone's microphone-session choice. */
@Composable
fun DictationPanel(prefs: DictationPrefs, sessions: Boolean, setup: String, noSmart: String, matchApp: Boolean = false, snippets: Boolean = false) {
    val DictationSettings = prefs
    var engine by remember { mutableStateOf(DictationSettings.engine) }
    var language by remember { mutableStateOf(DictationSettings.language) }
    var style by remember { mutableStateOf(DictationSettings.style) }
    var words by remember { mutableStateOf(DictationSettings.wordsText) }
    var rules by remember { mutableStateOf(DictationSettings.rulesText) }
    var shortcuts by remember { mutableStateOf(DictationSettings.snippetsText) }
    var minutes by remember { mutableStateOf(DictationSettings.sessionMinutes) }
    Panel {
        SectionTitle("Dictation keyboard")
        Text("Transcribe on", style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("On this $thisDevice", engine == "device") { engine = "device"; DictationSettings.engine = "device" }
            Pill("Turnwise AI", engine == "server") { engine = "server"; DictationSettings.engine = "server" }
        }
        Text(
            if (engine == "server") "Turnwise AI first, which handles Hinglish best. If it can't be reached in a few seconds, " +
                "this $thisDevice transcribes instead."
            else "Works offline and is instant. Best for plain English; mixed Hindi and English is less accurate.",
            style = MaterialTheme.typography.bodySmall,
        )
        Text("You speak", style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("English", language == "en-IN") { language = "en-IN"; DictationSettings.language = "en-IN" }
            Pill("Hinglish", language == "hi-IN") { language = "hi-IN"; DictationSettings.language = "hi-IN" }
        }
        Text(
            if (engine == "server") "For this $thisDevice's own recogniser, when Turnwise AI can't be reached. Turnwise AI always " +
                "understands Hindi and English mixed, and writes Hindi words in English letters."
            else if (language == "hi-IN") "Hindi and English mixed. Hindi words stay as you said them, written in English letters."
            else "English only. Any Hindi you say may come out translated into English.",
            style = MaterialTheme.typography.bodySmall,
        )
        Text("Writing style", style = MaterialTheme.typography.bodyMedium)
        val styles = (if (matchApp) listOf("auto" to "Match the app") else emptyList()) +
            listOf("clean" to "Clean", "formal" to "Formal", "casual" to "Casual")
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for ((key, label) in styles) Pill(label, style == key) { style = key; DictationSettings.style = key }
        }
        Text(
            when (style) {
                "formal" -> "Polished, professional wording, for email and documents."
                "casual" -> "Relaxed, like a chat message."
                "auto" -> "Casual in WhatsApp, Messages and other chats, formal in Gmail and Outlook, and your own words everywhere else."
                else -> "Your own words, without the ums, repeats and false starts. \"Four, no, five\" becomes \"5\"."
            } + if (engine == "server" || DictationSettings.smartOnPhone) "" else noSmart,
            style = MaterialTheme.typography.bodySmall,
        )
        if (sessions) {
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
        }
        OutlinedTextField(
            words, { words = it; DictationSettings.wordsText = it },
            label = { Text("Words to spell your way") },
            placeholder = { Text("Names, places, jargon, one per line. Fix a word it keeps mishearing with: wrong -> right") },
            modifier = Modifier.fillMaxWidth(), minLines = 2,
        )
        OutlinedTextField(
            rules, { rules = it; DictationSettings.rulesText = it },
            label = { Text("How you like your text") },
            placeholder = { Text("One rule per line, for example: Keep 'basically' when I say it.") },
            modifier = Modifier.fillMaxWidth(), minLines = 2,
        )
        Text(
            "After the keyboard types something, tap Fix and say what it got wrong. It corrects the message and can " +
                "suggest a word or a rule for these lists; nothing is added unless you tap Save. Fix needs Turnwise AI. " +
                "Rules are followed by Turnwise AI and by a phone that runs its own language model.",
            style = MaterialTheme.typography.bodySmall,
        )
        if (snippets) OutlinedTextField(
            shortcuts, { shortcuts = it; DictationSettings.snippetsText = it },
            label = { Text("Snippets") },
            placeholder = { Text("One per line: what you say = what gets typed\nmy calendar link = https://…") },
            modifier = Modifier.fillMaxWidth(), minLines = 2,
        )
        Text(
            "Say \"new line\" or \"new paragraph\" to break lines, and \"scratch that\" to drop what you just said.",
            style = MaterialTheme.typography.bodySmall,
        )
        Text(setup, style = MaterialTheme.typography.bodySmall, color = Mist)
    }
}

/** The last dictations from the keyboard, newest first; tap one to copy it. Shown only once there are some. */
@Composable
fun RecentDictations(prefs: DictationPrefs) {
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    var items by remember { mutableStateOf(prefs.history) }
    var copied by remember { mutableStateOf(-1) }
    if (items.isEmpty()) return
    Panel {
        SectionTitle("Recent dictations")
        Text("Tap one to copy it. Kept only on this $thisDevice.", style = MaterialTheme.typography.bodySmall)
        items.forEachIndexed { i, text ->
            Text(
                if (copied == i) "Copied" else text,
                style = MaterialTheme.typography.bodyMedium, maxLines = 3,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().clickable {
                    clipboard.setText(androidx.compose.ui.text.AnnotatedString(text))
                    copied = i
                },
            )
        }
        androidx.compose.material3.TextButton(onClick = { prefs.historyText = ""; items = emptyList() }) { Text("Clear") }
    }
}
