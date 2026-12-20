package com.rollingrecorder

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlin.math.roundToInt

// Settings panels both apps show. Android adds its own (listener, on-device models, calls, Cardputer) around them.

private class ServerState(val settings: JsonObject, val voices: Map<String, Int>)

private fun JsonObject.num(k: String, default: Double) = (this[k] as? JsonPrimitive)?.doubleOrNull ?: default
private fun JsonObject.flag(k: String, default: Boolean) = text(k)?.toBooleanStrictOrNull() ?: default
private fun fmt2(x: Double): String { val v = (x * 100).roundToInt(); return "${v / 100}.${(v % 100).toString().padStart(2, '0')}" }
private fun Double.round2() = (this * 100).roundToInt() / 100.0

/** The server's own settings: speaker detection, known voices, transcription and the account. [reload] refetches. */
@Composable
fun ServerPanels(api: Backend, reload: Int = 0) {
    val scope = rememberCoroutineScope()
    val polled = rememberPolled("server|$reload", cacheKey = "server") { ServerState(api.settings(), api.speakers()) }
    var forgetting by remember { mutableStateOf<String?>(null) }
    var saveError by remember { mutableStateOf<String?>(null) }
    val st = polled.value
    val s = st?.settings

    fun put(key: String, value: Any) {
        scope.launch {
            try {
                val body = buildJsonObject {
                    when (value) { is Boolean -> put(key, value); is Int -> put(key, value); is Double -> put(key, value); else -> put(key, value.toString()) }
                }
                val fresh = api.putSettings(body)
                polled.value = ServerState(fresh, polled.value?.voices ?: emptyMap())
                saveError = null
            } catch (t: Throwable) { saveError = errorText(t) }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        polled.error?.let { Banner(it, error = true) }
        saveError?.let { Banner("Not saved: $it", error = true) }
    if (s != null) {
        run {
            Panel {
                SectionTitle("Speaker detection")
                val ok = s.text("diarization") == "ok"
                Text(if (ok) "On" else "Off", style = MaterialTheme.typography.bodyLarge, color = if (ok) Green else Color(0xFFFF9B9B))
                Text(
                    if (ok) "pyannote community-1 on the server GPU."
                    else "${s.text("diarization")}. Accept the model terms at huggingface.co/pyannote/speaker-diarization-community-1, put HF_TOKEN in ~/.config/audio-notes/env and restart the service.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        run {
            Panel {
                SectionTitle("Known voices")
                if (st.voices.isEmpty()) Text("None yet. Open a note and tap a speaker's name to name them.", style = MaterialTheme.typography.bodySmall)
                st.voices.entries.sortedBy { it.key.lowercase() }.forEach { (name, n) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        VoiceChip(name, 36.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(name, style = MaterialTheme.typography.bodyLarge)
                            Text("$n voice sample${if (n == 1) "" else "s"}", style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton(onClick = { forgetting = name }) { Text("Forget", color = MaterialTheme.colorScheme.error) }
                    }
                }
                Stepper(
                    "Match threshold", "How alike a voice must sound to be recognised",
                    fmt2(s.num("match_threshold", 0.55)),
                    onMinus = { put("match_threshold", (s.num("match_threshold", 0.55) - 0.05).coerceAtLeast(0.3).round2()) },
                    onPlus = { put("match_threshold", (s.num("match_threshold", 0.55) + 0.05).coerceAtMost(0.95).round2()) },
                )
            }
        }
        run {
            Panel {
                SectionTitle("Transcription")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Remove background noise", style = MaterialTheme.typography.bodyLarge)
                        Text("Cleans the audio before transcribing", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(
                        s.flag("denoise", true), { put("denoise", it) },
                        colors = SwitchDefaults.colors(checkedTrackColor = Green, checkedThumbColor = Color.Black),
                    )
                }
                Stepper(
                    "Noise attenuation", "How hard noise is pushed down", "${s.num("atten_db", 30.0).toInt()} dB",
                    onMinus = { put("atten_db", (s.num("atten_db", 30.0).toInt() - 5).coerceAtLeast(5)) },
                    onPlus = { put("atten_db", (s.num("atten_db", 30.0).toInt() + 5).coerceAtMost(100)) },
                )
                Text("Language", style = MaterialTheme.typography.bodyLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("auto" to "Hindi + English", "hi" to "Hindi", "en" to "English").forEach { (k, l) ->
                        Pill(l, (s.text("language") ?: "auto") == k) { put("language", k) }
                    }
                }
                Text(
                    "Speech: ${s.text("asr_backend").orEmpty()} · Hinglish, English and summaries: ${s.text("llm").orEmpty()} via Ollama",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        run {
            Panel {
                SectionTitle("Account")
                val login = s.text("login").orEmpty()
                Text(
                    if (login.isEmpty()) "Owner (local)" else s.text("name").orEmpty().ifEmpty { login },
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    if (s.flag("owner", false)) "Your own notes, voices and Claude chats." else "Your notes are only visible to you.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
    }

    forgetting?.let { name ->
        ConfirmDialog("Forget $name's voice?", "Their name is removed from every note so the labels can be redone.", "Forget", true, { forgetting = null }) {
            forgetting = null
            scope.launch {
                try { api.forgetSpeaker(name); polled.refresh(); Bus.notesVersion++ } catch (t: Throwable) { saveError = errorText(t) }
            }
        }
    }
}

@Composable
fun PowerPanel(settings: Prefs) {
    val scope = rememberCoroutineScope()
    var wakerUrl by remember { mutableStateOf(settings.wakerUrl) }
    var msg by remember { mutableStateOf<String?>(null) }
    var confirmOff by remember { mutableStateOf<Boolean?>(null) }   // false = com, true = com-2
    val polled = rememberPolled("waker|$wakerUrl", cacheKey = "waker", every = { 5_000L }) { Waker.status() }
    val st = polled.value

    fun run(label: String, action: suspend () -> String?) {
        scope.launch {
            msg = label
            msg = try { action() } catch (t: Throwable) { errorText(t) }
            polled.refresh()
        }
    }

    @Composable
    fun Machine(name: String, role: String, up: Boolean?, llm: Boolean) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).background(when (up) { true -> Green; false -> Color(0xFFFF6B6B); null -> Mist }, CircleShape))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.bodyLarge)
                Text(when (up) { true -> "Online · $role"; false -> "Off · $role"; null -> role }, style = MaterialTheme.typography.bodySmall)
            }
            TextButton(enabled = up == false, onClick = { run("Waking $name…") { if (llm) { Waker.wake(true); "Wake sent to $name." } else if (Waker.wakeAndWait()) "${name.replaceFirstChar { it.uppercase() }} is up." else "$name did not come up. Try again." } }) { Text("Wake", color = if (up == false) Green else Mist) }
            TextButton(enabled = up == true, onClick = { confirmOff = llm }) { Text("Off", color = if (up == true) MaterialTheme.colorScheme.error else Mist) }
        }
    }

    Panel {
        SectionTitle("Power")
        Machine("GPU box", "Turnwise server", st?.server, llm = false)
        Machine("LLM box", "language model", st?.llm, llm = true)
        polled.error?.let { Text("Waker: $it", style = MaterialTheme.typography.bodySmall, color = Color(0xFFFF9B9B)) }
        msg?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        OutlinedTextField(
            value = wakerUrl,
            onValueChange = { wakerUrl = it; settings.wakerUrl = it },
            label = { Text("Waker address") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Text("The always-on phone that wakes the server. When Turnwise does not answer, the app asks it to wake the box and waits.", style = MaterialTheme.typography.bodySmall)
    }

    confirmOff?.let { llm ->
        val name = if (llm) "the LLM box" else "the GPU box"
        ConfirmDialog("Shut down $name?", "It powers off in a few seconds. Nothing wakes it again until you tap Wake or send a recording.", "Shut down", true, { confirmOff = null }) {
            confirmOff = null
            run("Shutting down $name…") { Waker.off(llm)?.let { "Could not shut down $name: $it" } ?: "$name is shutting down." }
        }
    }
}

@Composable
private fun Stepper(label: String, sub: String, value: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(sub, style = MaterialTheme.typography.bodySmall)
        }
        Box(Modifier.size(40.dp).background(Raised, CircleShape), contentAlignment = Alignment.Center) {
            IconButton(onClick = onMinus) { Icon(Icons.Rounded.Remove, "Less", tint = Color.White) }
        }
        Text(value, style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(72.dp), textAlign = TextAlign.Center)
        Box(Modifier.size(40.dp).background(Raised, CircleShape), contentAlignment = Alignment.Center) {
            IconButton(onClick = onPlus) { Icon(Icons.Rounded.Add, "More", tint = Color.White) }
        }
    }
}
