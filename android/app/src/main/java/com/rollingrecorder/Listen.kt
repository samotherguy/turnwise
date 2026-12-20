package com.rollingrecorder

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.material3.LinearProgressIndicator
import java.io.IOException
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

private val WINDOW_CHOICES = listOf(1, 2, 4, 6, 10)

/** Renders [sel] of the buffer into a temp file and loads it, a moment after the selection stops changing. */
suspend fun renderPreview(context: Context, ui: ListenUi, player: PreviewPlayer, snackbar: SnackbarHostState) {
    val s = ui.sel ?: run { if (player.title == "Selection") player.unload(); return }
    delay(500)
    ui.rendering = true
    val file = File(context.cacheDir, "preview_${++ui.renderSeq}.m4a")
    try {
        withContext(Dispatchers.IO) {
            ClipExporter.cut(ChunkStore(context), s.first, s.last, file)
            ensureActive()
            player.load(file, null, "Selection")
        }
    } catch (t: Throwable) {
        file.delete()
        if (t !is CancellationException) snackbar.showSnackbar("Could not preview: ${t.message}")
    }
    ui.rendering = false
}

/** Uploads a saved clip, remembers its note and offers to open it in the app. */
suspend fun sendToTurnwise(
    context: Context, snackbar: SnackbarHostState, clipId: Long, uri: Uri, name: String, createdMs: Long, openNote: (String) -> Unit,
) {
    val settings = Settings(context)
    try {
        val r = withContext(Dispatchers.IO) { Ingest.submit(context, uri, name, createdMs) }
        settings.setNoteId(clipId, r.id)
        if (snackbar.showSnackbar("Sent to Turnwise ✓", actionLabel = "Open") == SnackbarResult.ActionPerformed) openNote(r.id)
    } catch (t: Throwable) {
        snackbar.showSnackbar("Could not send: ${t.message}")
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ListenTab(ui: ListenUi, player: PreviewPlayer, snackbar: SnackbarHostState, padding: PaddingValues, openNote: (String) -> Unit) {
    val context = LocalContext.current
    val settings = remember { Settings(context) }
    val store = remember { ChunkStore(context) }
    val scope = rememberCoroutineScope()

    val status by RecorderState.status.collectAsState()
    val tick by RecorderState.chunkTick.collectAsState()
    val live by RecorderState.live.collectAsState()
    var busy by remember { mutableStateOf(false) }

    val now by produceState(System.currentTimeMillis()) {
        while (true) { value = System.currentTimeMillis(); delay(1_000) }
    }
    // chunkTick fires on every chunk close, export and prune, so no polling is needed.
    val chunks by produceState(emptyList<ChunkStore.Chunk>(), tick) {
        value = withContext(Dispatchers.IO) { store.list().onEach { it.levels } }
    }

    val startRecording = rememberStartRecording(snackbar)

    // Timeline facts.
    val spans = remember(chunks, live) {
        chunks.map { Blocks.Span(it.startMs, it.endMs, it.levels) } +
            listOfNotNull(live?.let { Blocks.Span(it.startMs, it.startMs + it.levels.size * 1000L, it.levels) })
    }
    val oldestStart = spans.minOfOrNull { it.startMs }
    val audioMs = chunks.sumOf { it.durationMs } + (live?.levels?.size ?: 0) * 1000L

    fun saveSelection(send: Boolean) {
        val s = ui.sel ?: return
        if (busy) return
        busy = true
        scope.launch {
            try {
                val r = withContext(Dispatchers.IO) { ClipExporter.export(context, store, s.first, s.last) }
                if (send) sendToTurnwise(context, snackbar, r.id, r.uri, r.name, s.first, openNote)
                else snackbar.showSnackbar("Saved ${r.name} (${fmtDur(r.durationMs)})")
            } catch (t: Throwable) {
                snackbar.showSnackbar("Could not save: ${t.message}")
            }
            busy = false
        }
    }

    val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    val batteryUnrestricted = power.isIgnoringBatteryOptimizations(context.packageName)

    var source by remember { mutableStateOf(settings.listenSource) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("Phone", source == "phone") { source = "phone"; settings.listenSource = "phone" }
                Pill("Cardputer", source == "cardputer") { source = "cardputer"; settings.listenSource = "cardputer" }
            }
        }
        if (source == "cardputer") {
            item { CardputerPanel(settings, snackbar, openNote) }
            if (status != Status.STOPPED) item {
                Panel {
                    Text("The phone is still listening too", style = MaterialTheme.typography.titleMedium)
                    Text("Both buffers fill in parallel. Switch to Phone to stop it or to send from it.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (source == "phone") item {
            ListenHero(
                status = status,
                detail = if (status == Status.PAUSED && RecorderState.callBlocked.value) "Android blocked call capture on this phone. Resumes when the call ends." else null,
                subtitle = if (oldestStart == null) "Nothing buffered yet"
                else "Last ${settings.windowHours} h kept · ${fmtDur(audioMs)} since ${clock(oldestStart)}",
                onStart = startRecording,
                onStop = { RecorderService.stop(context) },
            )
        }
        if (source == "phone") item { LivePanel(status) }
        if (source == "phone" && !batteryUnrestricted) {
            item {
                Panel {
                    Text("Keep it alive", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Battery optimisation can stop background apps. Allow unrestricted use so listening is never killed.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedButton(onClick = {
                        val i = Intent(
                            android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:${context.packageName}")
                        )
                        try { context.startActivity(i) } catch (_: ActivityNotFoundException) {}
                    }) { Text("Allow unrestricted battery use") }
                }
            }
        }
        if (source == "phone") item {
            FindTheMoment(
                ui, spans, now, player, busy,
                saveLabel = "Save clip",
                onSave = { saveSelection(send = false) },
                onSend = { saveSelection(send = true) },
            )
        }
    }
}

/** The Cardputer as the listener: what it holds, and send the last N minutes through Turnwise. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun CardputerPanel(settings: Settings, snackbar: SnackbarHostState, openNote: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var base by remember { mutableStateOf(settings.cardputerUrl) }
    var finding by remember { mutableStateOf(false) }
    var findTick by remember { mutableIntStateOf(0) }
    var minutes by remember { mutableIntStateOf(30) }
    var busy by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(findTick) {
        if (base.isBlank() || findTick > 0) {
            finding = true
            Cardputer.discover(context)?.let { base = it; settings.cardputerUrl = it }
            finding = false
        }
    }
    // The device serves one request at a time, so while a send is streaming chunks the status poll would only
    // time out and paint a false "can't reach" line: keep showing the last status instead.
    var last by remember { mutableStateOf<Cardputer.Status?>(null) }
    val polled = rememberPolled("cardputer|$base", every = { 5_000L }) {
        if (base.isBlank()) throw IOException("Cardputer not found on this network")
        if (busy != null && last != null) last!! else Cardputer.status(base).also { last = it }
    }
    val st = polled.value
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionTitle("Cardputer")
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { findTick++ }, enabled = !finding) { Text(if (finding) "Looking…" else "Find", color = Green) }
        }
        when {
            finding && st == null -> Text("Looking for the Cardputer on this network…", style = MaterialTheme.typography.bodySmall)
            st == null -> Text(if (polled.error != null) "Cardputer not found. Same Wi-Fi as the phone? Tap Find, or set its address in Settings." else "Connecting…", style = MaterialTheme.typography.bodySmall, color = if (polled.error != null) Color(0xFFFF9B9B) else Mist)
            else -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).background(if (st.recording) Color(0xFFFF4D4D) else Mist, CircleShape))
                    Spacer(Modifier.width(10.dp))
                    Text(if (st.recording) "Listening · ${st.chunks} chunks, about ${fmtDur(st.chunks * 5 * 60_000L)} buffered" else "Not listening", style = MaterialTheme.typography.bodyLarge)
                }
                Text("Battery ${st.battery}% · card ${st.sdFree / 1_000_000_000} GB free · ${base.removePrefix("http://")}", style = MaterialTheme.typography.bodySmall)
                if (polled.error != null) Text("Cardputer busy or out of reach, retrying…", style = MaterialTheme.typography.bodySmall, color = Mist)
                Text("Send the last", style = MaterialTheme.typography.bodyLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(15, 30, 60, 120).forEach { m -> Pill(if (m < 60) "$m min" else "${m / 60} h", minutes == m) { minutes = m } }
                }
                Button(
                    onClick = {
                        busy = "Starting"; progress = 0f
                        scope.launch {
                            try {
                                val up = Cardputer.sendLast(context, base, minutes) { label, p -> busy = label; progress = p }
                                Bus.notesVersion++
                                if (up.duplicate) snackbar.showSnackbar("Already transcribed. Opening it.")
                                openNote(up.id)
                            } catch (t: Throwable) { snackbar.showSnackbar("Could not send: ${errorText(t)}") }
                            busy = null
                        }
                    },
                    enabled = busy == null && st.recording || busy == null && st.chunks > 0, modifier = Modifier.fillMaxWidth().height(48.dp),
                ) {
                    if (busy != null) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.Black) else Icon(Icons.Rounded.Send, null)
                    Spacer(Modifier.width(8.dp)); Text(busy ?: "Send to Turnwise")
                }
                if (busy != null) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), color = Green)
                Text("Pulls the chunks over Wi-Fi, joins them, and sends one recording. The phone and the Cardputer must be on the same network.", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** Start listening, asking for the microphone (and notifications, so Stop stays reachable) first. */
@Composable
fun rememberStartRecording(snackbar: SnackbarHostState): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (granted(context, Manifest.permission.RECORD_AUDIO)) RecorderService.start(context)
        else scope.launch { snackbar.showSnackbar("The microphone permission is needed to record.") }
    }
    return {
        val missing = listOfNotNull(
            Manifest.permission.RECORD_AUDIO.takeUnless { granted(context, it) },
            Manifest.permission.POST_NOTIFICATIONS.takeIf { Build.VERSION.SDK_INT >= 33 && !granted(context, it) },
        )
        if (missing.isEmpty()) RecorderService.start(context) else launcher.launch(missing.toTypedArray())
    }
}

@Composable
fun ClipsTab(player: PreviewPlayer, snackbar: SnackbarHostState, padding: PaddingValues, openNote: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var savedTick by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    val saved by produceState<List<SavedClip>?>(null, savedTick) {
        value = withContext(Dispatchers.IO) { runCatching { ClipExporter.listSaved(context) }.getOrDefault(emptyList()) }
    }
    fun playSaved(clip: SavedClip) {
        scope.launch {
            try {
                player.load(null, clip.uri, clip.name)
                player.playFrom(0)
            } catch (t: Throwable) {
                snackbar.showSnackbar("Could not play: ${t.message}")
            }
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { PageTitle("Clips") }
        if (saved?.isEmpty() == true) {
            item {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(top = 24.dp)) {
                    Duo(Mood.SLEEP, Modifier.width(200.dp), caption = true)
                    Spacer(Modifier.height(16.dp))
                    Text("No clips yet. Pick a moment on the Listen tab and save it; clips also land in Recordings/RollingRecorder.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        itemsIndexed(saved ?: emptyList()) { i, clip ->
            SavedClipRow(
                clip = clip, index = i,
                isPlaying = player.title == clip.name && player.playing,
                busy = busy,
                onPlay = { if (player.title == clip.name && player.ready) player.toggle() else playSaved(clip) },
                onSend = {
                    if (!busy) scope.launch {
                        busy = true
                        sendToTurnwise(context, snackbar, clip.id, clip.uri, clip.name, clip.addedMs, openNote)
                        savedTick++
                        busy = false
                    }
                },
                onOpen = { clip.noteId?.let(openNote) },
                onShare = { shareClip(context, clip.uri) },
            )
        }
    }
}

/** The phone-side settings: how much to keep and where Turnwise lives. */
@Composable
fun ListenerSettings(onAddressChanged: () -> Unit) {
    val context = LocalContext.current
    val settings = remember { Settings(context) }
    val store = remember { ChunkStore(context) }
    val scope = rememberCoroutineScope()
    var windowHours by remember { mutableIntStateOf(settings.windowHours) }
    var turnwiseUrl by remember { mutableStateOf(settings.turnwiseUrl) }
    Panel {
        SectionTitle("Rolling window")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WINDOW_CHOICES.forEach { h ->
                Pill("${h}h", windowHours == h) {
                    windowHours = h
                    settings.windowHours = h
                    scope.launch(Dispatchers.IO) {
                        store.prune(settings.windowMs, keepFromMs = settings.recordMark)
                        RecorderState.chunkTick.value = RecorderState.chunkTick.value + 1
                    }
                }
            }
        }
        val maxMb = windowHours * 3600L * BIT_RATE / 8 / 1_000_000L
        Text("Uses up to about $maxMb MB. A shorter window deletes older audio straight away.", style = MaterialTheme.typography.bodySmall)
    }
    Spacer(Modifier.height(16.dp))
    Panel {
        SectionTitle("Server")
        OutlinedTextField(
            value = turnwiseUrl,
            onValueChange = { turnwiseUrl = it; settings.turnwiseUrl = it },
            label = { Text("Turnwise address") },
            leadingIcon = { Icon(Icons.Rounded.Cloud, null) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Text("Your Tailscale Serve address for Turnwise. The phone must be on the tailnet.", style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = onAddressChanged) { Text("Reconnect", color = Green) }
        var cardputerUrl by remember { mutableStateOf(settings.cardputerUrl) }
        OutlinedTextField(
            value = cardputerUrl,
            onValueChange = { cardputerUrl = it; settings.cardputerUrl = it },
            label = { Text("Cardputer address (blank = find it)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** Live transcript: a draft that reads along, lyrics-style, only while this is on and the screen is open. */
@Composable
private fun LivePanel(status: Status) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val st by LiveAsr.state.collectAsState()
    val lifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current
    DisposableEffect(lifecycle) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_STOP) LiveAsr.stop() }
        lifecycle.lifecycle.addObserver(obs)
        onDispose { lifecycle.lifecycle.removeObserver(obs); LiveAsr.stop() }
    }
    val listening = status == Status.RECORDING || status == Status.CALL
    val on = st.phase != LiveAsr.Phase.OFF && st.phase != LiveAsr.Phase.ERROR
    LaunchedEffect(listening) { if (!listening) LiveAsr.stop() }      // no audio, nothing to transcribe: free the GPU
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Live transcript", style = MaterialTheme.typography.titleMedium)
                Text(
                    when (st.phase) {
                        LiveAsr.Phase.OFF -> if (listening) "Read along as it is said. Runs on the phone's GPU only while this is on." else "Start listening first."
                        LiveAsr.Phase.ERROR -> st.detail
                        LiveAsr.Phase.ON -> if (st.pending) "Transcribing…" else "Listening for the next pause…"
                        else -> st.detail
                    },
                    style = MaterialTheme.typography.bodySmall, color = if (st.phase == LiveAsr.Phase.ERROR) MaterialTheme.colorScheme.error else Mist,
                )
            }
            if (on) TextButton(onClick = { LiveAsr.stop() }) { Text("Stop", color = MaterialTheme.colorScheme.error) }
            else Button(onClick = { LiveAsr.start(context) }, enabled = listening, colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Color.Black)) { Text("Live") }
        }
        if (st.phase == LiveAsr.Phase.DOWNLOADING) LinearProgressIndicator(progress = { st.progress }, Modifier.fillMaxWidth(), color = Green)
        if (st.lines.isNotEmpty() || st.phase == LiveAsr.Phase.ON) {
            val list = androidx.compose.foundation.lazy.rememberLazyListState()
            LaunchedEffect(st.lines.size, st.pending) { if (st.lines.isNotEmpty()) list.animateScrollToItem(st.lines.size) }
            val pulse by rememberInfiniteTransition(label = "live").animateFloat(0.3f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "pulse")
            LazyColumn(Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 320.dp), state = list, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                itemsIndexed(st.lines) { i, line ->
                    val last = i == st.lines.lastIndex && !st.pending
                    Text(line.text, style = if (last) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
                        color = if (last) Color.White else Mist.copy(alpha = 0.55f + 0.45f * (i + 1f) / (st.lines.size + 1f)))
                }
                if (st.pending || (st.phase == LiveAsr.Phase.ON && st.lines.isEmpty())) item {
                    Text(if (st.pending) "…" else "Say something", style = MaterialTheme.typography.titleLarge, color = Color.White.copy(alpha = pulse))
                }
            }
        }
    }
}

@Composable
private fun SavedClipRow(
    clip: SavedClip, index: Int, isPlaying: Boolean, busy: Boolean,
    onPlay: () -> Unit, onSend: () -> Unit, onOpen: () -> Unit, onShare: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)).background(Brush.linearGradient(TILE_GRADIENTS[index % TILE_GRADIENTS.size])),
            contentAlignment = Alignment.Center,
        ) { Icon(if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.GraphicEq, null, tint = Color.White) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                clipTitle(clip.name),
                style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (isPlaying) Green else Color.White,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (clip.noteId != null) {
                    Text("In Turnwise", color = Green, style = MaterialTheme.typography.labelSmall)
                    Text(" · ", style = MaterialTheme.typography.bodySmall)
                }
                Text(
                    "${fmtDur(clip.durationMs)} · ${"%.1f".format(clip.sizeBytes / 1_000_000.0)} MB",
                    style = MaterialTheme.typography.bodySmall, maxLines = 1,
                )
            }
        }
        IconButton(onClick = onPlay, modifier = Modifier.size(40.dp)) { Icon(if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (isPlaying) "Pause" else "Play", tint = Color.White) }
        if (clip.noteId != null) {
            IconButton(onClick = onOpen, modifier = Modifier.size(40.dp)) { Icon(Icons.Rounded.OpenInNew, "Open in Turnwise", tint = Green) }
        } else {
            IconButton(onClick = onSend, enabled = !busy, modifier = Modifier.size(40.dp)) { Icon(Icons.Rounded.Send, "Send to Turnwise", tint = Color.White) }
        }
        IconButton(onClick = onShare, modifier = Modifier.size(40.dp)) { Icon(Icons.Rounded.Share, "Share", tint = Mist) }
    }
}

