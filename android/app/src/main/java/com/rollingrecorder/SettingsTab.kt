package com.rollingrecorder

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

@Composable
fun SettingsTab(padding: PaddingValues) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val settings = remember { Settings(context) }
    var reconnect by remember { mutableIntStateOf(0) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { PageTitle("Settings") }
        item { Column { ListenerSettings(onAddressChanged = { reconnect++ }) } }
        item {
            DictationPanel(
                settings, sessions = false,
                setup = "To use it: Android Settings › General management › Keyboard list and default › turn on Turnwise. " +
                    "Then, in any text box, pick Turnwise with the keyboard button at the bottom right.",
                noSmart = " On this phone only the basic clean-up applies; the Server setting does all of it.",
                matchApp = true,
                snippets = true,
            )
        }
        item { RecentDictations(settings) }
        item { OnDevicePanel() }
        item { PowerPanel(settings) }
        if (BuildConfig.CALL_CAPTURE) item { CallsPanel() }
        item { CardputerGuide() }
        item { ServerPanels(AndroidBackend, reconnect) }
    }
}

/** How the Cardputer recorder fits in, for the Settings page. */
@Composable
private fun CardputerGuide() {
    var open by remember { mutableStateOf(false) }
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionTitle("Cardputer")
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { open = !open }) { Text(if (open) "Hide" else "Guide", color = Green) }
        }
        Text("A pocket recorder that listens all day and keeps the last 10 hours on its card. Use it instead of the phone's mic from the Listen tab.", style = MaterialTheme.typography.bodySmall)
        if (open) {
            listOf(
                "Listen tab" to "Switch the source to Cardputer. The app finds it on the same Wi-Fi (home network or this phone's hotspot \"Wifi\"), shows what it holds, and Send pulls the last 15 min to 2 h and sends it to Turnwise like any recording.",
                "On the device" to "The top bar shows REC while it records, the time, battery and Wi-Fi. Recording never stops, whatever is on screen.",
                "Home menu" to "Arrows and Enter, or a number, open an app. The ` key (top left, esc) always returns home.",
                "1 Recorder" to "Elapsed time and what is on the card. m keeps the last 30 minutes safe from the rolling buffer. r stops and starts listening.",
                "2 Aircon" to "Mitsubishi Electric remote through the infrared LED on the top edge. p power, - and = temperature, m mode, f fan, Enter resends.",
                "3 GPU box" to "Shows whether com and com-2 are on. w wakes com, l wakes com-2, o twice shuts com down. Works through the waker phone at home.",
                "4 Bookmark" to "Type a label and press Enter: it is stamped with the time and keeps that chunk. Useful mid-meeting.",
                "5 Clock" to "A big clock, the date, and how much is buffered.",
                "6 Network" to "Which Wi-Fi it is on and its address. w turns Wi-Fi off to save battery; the app then cannot reach it until you turn it back on.",
                "Charging" to "Expect close to 10 hours on a charge with Wi-Fi on. Charge over USB-C every night; it recovers and resumes recording by itself.",
                "Address" to "Blank means the app looks for it over the network. If it cannot be found, type the address shown in the device's Network app into the field under Listener settings.",
            ).forEach { (k, v) ->
                Text(k, style = MaterialTheme.typography.bodyLarge)
                Text(v, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** Wake or shut down the Turnwise box (com) and the LLM box (com-2) through the waker phone. */
/** Where recordings are transcribed, and the models the phone needs for its own pipeline. */
@Composable
private fun OnDevicePanel() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val settings = remember { Settings(context) }
    val scope = rememberCoroutineScope()
    var on by remember { mutableStateOf(settings.transcribeOn) }
    var tick by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf<String?>(null) }
    val progress by Models.progress.collectAsState()
    var modelsUrl by remember { mutableStateOf(settings.modelsUrl) }
    Panel {
        SectionTitle("Transcribe")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("On the box", on == "box") { on = "box"; settings.transcribeOn = "box" }
            Pill("On this phone", on == "phone") { on = "phone"; settings.transcribeOn = "phone" }
        }
        Text(
            if (on == "phone") "Nothing leaves the phone: speakers, transcript (Hinglish, no English column) and summary are made here on the GPU, about half an hour per hour of audio. A note can be redone on the box later from its menu."
            else "Recordings go to the Turnwise box for the full pipeline (waking it if needed).",
            style = MaterialTheme.typography.bodySmall, color = Mist,
        )
        var quality by remember { mutableStateOf(settings.asrQuality) }
        Text("Speech model on the phone", style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("auto" to "Auto", "light" to "Light (0.6B)", "better" to "Better (1.7B)").forEach { (k, l) -> Pill(l, quality == k) { quality = k; settings.asrQuality = k } }
        }
        Text("The 1.7B takes about 5 GB of memory while it runs; Auto uses it only when the phone has that free, otherwise the 0.6B.", style = MaterialTheme.typography.bodySmall, color = Mist)
        SectionTitle("On-device models")
        val have = remember(tick, progress) { Models.ALL.associateWith { Models.has(context, it) } }
        Models.ALL.forEach { m ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(m.label, style = MaterialTheme.typography.bodyMedium)
                    val p = progress
                    Text(
                        when {
                            p != null && p.name == m.name -> "Downloading · ${p.done shr 20} of ${p.size shr 20} MB"
                            have[m] == true -> "${m.size shr 20} MB · ready"
                            else -> "${m.size shr 20} MB · not downloaded"
                        },
                        style = MaterialTheme.typography.bodySmall, color = if (have[m] == true) Green else Mist,
                    )
                }
                if (have[m] == true) TextButton(onClick = { Models.delete(context, m); tick++ }) { Text("Delete", color = Mist) }
            }
        }
        val missing = Models.ALL.filter { have[it] != true }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(busy ?: "${Models.bytesOnDisk(context) shr 20} MB on the phone", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = Mist)
            if (missing.isNotEmpty()) TextButton(enabled = busy == null, onClick = {
                busy = "Downloading…"
                scope.launch(Dispatchers.IO) {
                    try { for (m in Models.ALL) if (!Models.has(context, m)) Models.download(context, m); busy = null } catch (t: Throwable) { busy = errorText(t) }
                    tick++
                }
            }) { Text("Download all (${missing.sumOf { it.size } shr 20} MB)", color = Green) }
        }
        OutlinedTextField(
            value = modelsUrl, onValueChange = { modelsUrl = it; settings.modelsUrl = it },
            label = { Text("Models from (blank = the box)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** Experimental call capture: a switch, and the accessibility service it depends on. */
@Composable
private fun CallsPanel() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val settings = remember { Settings(context) }
    var on by remember { mutableStateOf(settings.callCapture) }
    var serviceOn by remember { mutableStateOf(CallCaptureService.enabled(context)) }
    androidx.compose.runtime.LaunchedEffect(Unit) { while (true) { serviceOn = CallCaptureService.enabled(context); kotlinx.coroutines.delay(2_000) } }   // picks up the toggle when you come back from Settings
    Panel {
        SectionTitle("Calls")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Keep recording through calls", style = MaterialTheme.typography.bodyLarge)
                Text("Experimental. On Samsung phones both sides come through, at the ear too (WhatsApp confirmed); on other phones VoIP calls may give only your side.", style = MaterialTheme.typography.bodySmall)
            }
            Switch(on, { on = it; settings.callCapture = it }, colors = SwitchDefaults.colors(checkedTrackColor = Green, checkedThumbColor = Color.Black))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (serviceOn) "Accessibility service: on" else "Accessibility service: off (needed for calls)", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = if (serviceOn) Green else MaterialTheme.colorScheme.error)
            TextButton(onClick = { CallCaptureService.openSettings(context) }) { Text("Open", color = Green) }
        }
        if (!serviceOn) Text("Android 13+: if the toggle is greyed out, go to App info → ⋮ → Allow restricted settings first. Check your local law on recording calls.", style = MaterialTheme.typography.bodySmall)
    }
}


/** The last dictations from the keyboard, newest first; tap one to copy it. */
@Composable
private fun RecentDictations(settings: Settings) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var items by remember { mutableStateOf(settings.dictationHistory) }
    var copied by remember { mutableStateOf(-1) }
    if (items.isEmpty()) return
    Panel {
        SectionTitle("Recent dictations")
        Text("Tap one to copy it. Kept only on this phone.", style = MaterialTheme.typography.bodySmall)
        items.forEachIndexed { i, text ->
            Text(
                if (copied == i) "Copied" else text,
                style = MaterialTheme.typography.bodyMedium, maxLines = 3,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().clickable {
                    val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("Dictation", text))
                    copied = i
                },
            )
        }
        TextButton(onClick = { settings.dictationHistory = emptyList(); items = emptyList() }) { Text("Clear") }
    }
}
