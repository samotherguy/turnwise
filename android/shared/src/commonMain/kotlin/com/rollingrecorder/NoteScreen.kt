package com.rollingrecorder

import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.TextButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Button
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.border
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

private val MODES = listOf("hinglish" to "Hinglish", "english" to "English", "text" to "Original")

/** What a turn says in the chosen mode, and the English line shown under Hinglish when it differs. */
fun turnLines(s: Segment, mode: String): Pair<String, String?> = when (mode) {
    "english" -> (s.english ?: s.text) to null
    "text" -> s.text to null
    else -> {
        val main = s.hinglish ?: s.text
        main to s.english?.takeIf { it.isNotBlank() && it != main }
    }
}

/** Turns as plain text for another app: "Name (0:42): what they said", a blank line between turns. */
fun transcriptText(n: Note, segs: List<Segment>, mode: String): String =
    segs.joinToString("\n\n") { s -> "${n.speakerName(s.speaker)} (${tsLabel(s.start)}): ${turnLines(s, mode).first.trim()}" }

/** A file name other apps will take: the title without characters that file systems refuse, then .md */
fun fileName(title: String): String =
    title.replace(Regex("[\\\\/:*?\"<>|\\n\\r\\t]"), " ").replace(Regex("\\s+"), " ").trim().take(80).ifEmpty { "Turnwise note" } + ".md"

/** The app's one audio player, as the note screen drives it: Android's MediaPlayer or iOS's AVPlayer. */
interface Playback {
    val noteId: String?
    val playing: Boolean
    val positionMs: Long
    val durationMs: Long
    /** Loads [n]'s audio from [url] (once) and plays from [sec]. */
    suspend fun playNote(n: Note, url: String, sec: Double)
    fun turnIndex(): Int
    fun stepTurn(d: Int)
    fun toggle()
    fun seek(ms: Long)
    fun unload()
}

/** Last turn starting at or before [sec] (10 ms slack, as in the web player). */
fun turnAt(segs: List<Segment>, sec: Double): Int {
    var i = -1
    for (k in segs.indices) { if (segs[k].start <= sec + 0.01) i = k else break }
    return i
}

@Composable
fun NoteScreen(
    id: String, atSec: Double?, api: Backend, player: Playback, snackbar: SnackbarHostState, padding: PaddingValues,
    back: () -> Unit, openChats: (String) -> Unit, openNote: (String) -> Unit = {},
    /** Android's on-device notes: send the recording to the box and return the new note's id. Null hides the action. */
    redoOnBox: (suspend (String) -> String)? = null,
    /** Opens the phone's share sheet with a file: its name and text. Null hides Share. */
    share: ((String, String) -> Unit)? = null,
) {
    val isPhone = isPhoneNote(id)
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val polled = rememberPolled("note:$id", every = { n -> if (n.status.state !in setOf("done", "error")) 3_000L else null }) {
        api.note(id)
    }
    var mode by rememberSaveable { mutableStateOf("hinglish") }
    var dialog by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    var loadingAudio by remember { mutableStateOf(false) }
    // Picking turns to copy: null when not picking, else the chosen turn indexes.
    var picked by remember { mutableStateOf<Set<Int>?>(null) }
    val listState = rememberLazyListState()
    val n = polled.value

    fun play(note: Note, sec: Double) {
        scope.launch {
            loadingAudio = true
            try { player.playNote(note, api.audioUrl(note.id), sec) } catch (t: Throwable) { snackbar.showSnackbar("Could not play: ${errorText(t)}") }
            loadingAudio = false
        }
    }
    fun patch(body: JsonObject, done: String? = null) {
        scope.launch {
            try {
                polled.value = api.patchNote(id, body).also { PollCache["note:$id"] = it }
                Bus.notesVersion++
                done?.let { snackbar.showSnackbar(it) }
            } catch (t: Throwable) { snackbar.showSnackbar(errorText(t)) }
        }
    }

    // Opened from a chat source: start playing there once the note is in.
    var sought by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(n != null) {
        if (n != null && atSec != null && !sought) { sought = true; play(n, atSec) }
    }

    val header = 1   // items before the turns in the list below
    val playingHere = n != null && player.noteId == n.id
    val playingIdx = if (playingHere) player.turnIndex() else -1
    // Follow the playing turn, but only while the user is following (the previous turn was on screen).
    var lastIdx by remember { mutableIntStateOf(-1) }
    LaunchedEffect(playingIdx) {
        if (playingIdx >= 0 && player.playing) {
            val visible = listState.layoutInfo.visibleItemsInfo.map { it.index }
            val prevShown = lastIdx < 0 || (lastIdx + header) in visible
            if (prevShown && (playingIdx + header) !in visible.dropLast(1)) listState.animateScrollToItem(playingIdx + header, -300)
        }
        lastIdx = playingIdx
    }

    fun copy(text: String, what: String) {
        clipboard.setText(AnnotatedString(text))
        scope.launch { snackbar.showSnackbar("$what copied") }
    }

    Box(Modifier.fillMaxSize()) {
    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = padding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                TopBar(back, "Notes") {
                    if (n?.status?.state == "done" && share != null) IconButton(onClick = {
                        scope.launch {
                            // The whole note as Markdown: title, date, summary, action items and every turn with
                            // speaker and time. Reads as plain text anywhere and formats in Notes, Docs, Notion, Obsidian.
                            try { share(fileName(n.title), api.markdown(id)) } catch (t: Throwable) { snackbar.showSnackbar(errorText(t)) }
                        }
                    }) { Icon(Icons.Rounded.Share, "Share as a file", tint = Color.White) }
                    if (n?.status?.state == "done") IconButton(onClick = { openChats(id) }) { Icon(Icons.AutoMirrored.Rounded.Chat, "Ask about this recording", tint = Color.White) }
                    Box {
                        IconButton(onClick = { menu = true }, enabled = n != null) { Icon(Icons.Rounded.MoreVert, "More actions", tint = Color.White) }
                        DropdownMenu(menu, { menu = false }, containerColor = Raised) {
                            listOf(
                                "ask" to "Ask about this recording", "rename" to "Rename", "folder" to "Move to folder…",
                                "transcript" to "Copy transcript", "pick" to "Copy some turns…", "copy" to "Copy markdown", "retry" to (if (isPhone) "Re-transcribe on this $thisDevice" else "Re-transcribe"),
                            ).plus(if (isPhone && redoOnBox != null) listOf("box" to "Redo on the box (full quality)") else emptyList()).plus("delete" to "Delete").forEach { (k, l) ->
                                DropdownMenuItem(
                                    text = { Text(l, color = if (k == "delete") MaterialTheme.colorScheme.error else Color.White) },
                                    onClick = {
                                        menu = false
                                        when (k) {
                                            "ask" -> openChats(id)
                                            "transcript" -> n?.let { copy(transcriptText(it, it.segments, mode), "Transcript") }
                                            "pick" -> { picked = emptySet(); scope.launch { snackbar.showSnackbar("Tap the turns you want, then Copy") } }
                                            "copy" -> scope.launch {
                                                try { clipboard.setText(AnnotatedString(api.markdown(id))); snackbar.showSnackbar("Markdown copied") }
                                                catch (t: Throwable) { snackbar.showSnackbar(errorText(t)) }
                                            }
                                            else -> dialog = k
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
                if (n == null) {
                    polled.error?.let { Banner(it, error = true) } ?: Text("Loading…", style = MaterialTheme.typography.bodySmall)
                    return@Column
                }
                Column {
                    Text(n.title, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.clickable { dialog = "rename" })
                    Text(
                        listOfNotNull(dateTimeLabel(n.created), durLabel(n.duration).ifEmpty { null }, n.folder.ifEmpty { null }, n.backend)
                            .joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                polled.error?.let { Banner(it, error = true) }
                if (n.status.state !in setOf("done", "error")) Progress(n.status)
                if (n.status.state == "error") Banner(n.status.detail.ifEmpty { "Transcription failed." }, error = true)
                n.warning?.let { Banner(it) }
                if (n.status.state != "recording") NoteTransport(n, player, loadingAudio) { play(n, 0.0) }
                if (n.summary.isNotBlank()) Panel { SectionTitle("Summary"); MdText(n.summary) }
                if (n.actionItems.isNotEmpty()) Panel {
                    SectionTitle("Action items")
                    n.actionItems.forEach { a ->
                        Row {
                            Text("•", color = Green, modifier = Modifier.width(16.dp))
                            Text(
                                androidx.compose.ui.text.buildAnnotatedString {
                                    a.owner?.let { pushStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.Bold)); append("$it: "); pop() }
                                    append(a.item)
                                },
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
                if (n.segments.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MODES.forEach { (k, l) -> Pill(l, mode == k) { mode = k } }
                }
            }
        }
        if (n != null) itemsIndexed(n.segments, key = { i, _ -> i }) { i, s ->
            val sel = picked
            Turn(
                s, n.speakerName(s.speaker), mode, playing = i == playingIdx,
                picked = sel?.contains(i),
                onPlay = { if (sel != null) picked = if (i in sel) sel - i else sel + i else play(n, s.start) },
                onHold = { picked = (sel ?: emptySet()) + i },
                onRename = { dialog = "spk:${s.speaker}" },
            )
        }
        // Room for the copy bar, so it never covers the last turn.
        if (picked != null) item { Spacer(Modifier.height(72.dp)) }
    }
    val sel = picked
    if (n != null && sel != null) Row(
        Modifier.align(Alignment.BottomCenter).padding(start = padding.side(), end = padding.side(), bottom = padding.calculateBottomPadding())
            .fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(Raised).padding(start = 20.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(if (sel.isEmpty()) "Tap turns to pick them" else "${sel.size} picked", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        TextButton(onClick = { picked = null }) { Text("Cancel", color = Mist) }
        Button(
            onClick = {
                copy(transcriptText(n, sel.sorted().map { n.segments[it] }, mode), if (sel.size == 1) "Turn" else "${sel.size} turns")
                picked = null
            },
            enabled = sel.isNotEmpty(),
            colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Color.Black),
        ) { Text("Copy", fontWeight = FontWeight.SemiBold) }
    }
    }

    val note = n ?: return
    when (val d = dialog) {
        "rename" -> PromptDialog("Title", note.title, { dialog = null }, { t ->
            dialog = null
            if (t.isNotBlank() && t != note.title) patch(buildJsonObject { put("title", t.trim()) })
        })
        "folder" -> FolderDialog(note.folder, { dialog = null }, api::folders) { f ->
            dialog = null
            patch(buildJsonObject { put("folder", f) }, if (f.isEmpty()) "Removed from folder" else "Moved to $f")
        }
        "box" -> ConfirmDialog("Redo on the box?", "The recording is sent to the Turnwise box (waking it if needed) for the full transcript with English and better speakers. The phone copy is replaced by the box's note.", "Send", false, { dialog = null }) {
            dialog = null
            scope.launch {
                try {
                    if (player.noteId == id) player.unload()
                    val newId = redoOnBox!!(id)
                    Bus.notesVersion++; back(); openNote(newId)
                } catch (t: Throwable) { snackbar.showSnackbar(errorText(t)) }
            }
        }
        "retry" -> ConfirmDialog("Re-transcribe?", "The transcript, summary and speaker labels will be regenerated.", "Re-transcribe", false, { dialog = null }) {
            dialog = null
            scope.launch {
                try { api.retranscribe(id); polled.refresh(); Bus.notesVersion++ } catch (t: Throwable) { snackbar.showSnackbar(errorText(t)) }
            }
        }
        "delete" -> ConfirmDialog("Delete \"${note.title}\"?", "The recording and transcript will be removed. This cannot be undone.", "Delete", true, { dialog = null }) {
            dialog = null
            scope.launch {
                try {
                    if (player.noteId == id) player.unload()
                    api.deleteNote(id); Bus.notesVersion++; back()
                } catch (t: Throwable) { snackbar.showSnackbar(errorText(t)) }
            }
        }
        null -> {}
        else -> if (d.startsWith("spk:")) {
            val key = d.removePrefix("spk:")
            PromptDialog(
                "Name ${note.speakerName(key)}", note.speakers[key] ?: "", { dialog = null },
                { name ->
                    dialog = null
                    patch(buildJsonObject { putJsonObject("speakers") { put(key, name.trim()) } })
                    if (name.isNotBlank() && name.trim() !in Voices.palette) Voices.palette = Voices.palette + name.trim()
                },
                placeholder = "Name", message = "This voice will be recognised in future recordings.",
            )
        }
    }
}

@Composable
private fun Progress(st: NoteStatus) {
    val now by produceState(nowSec()) { while (true) { value = nowSec(); delay(1_000) } }
    val cur = if (st.state == "convert") 0 else STEPS.indexOf(st.state)
    if (cur < 0) { Banner("${STATE_LABELS[st.state] ?: st.state}…"); return }
    Panel(gap = 8.dp) {
        Text(
            "Step ${cur + 1} of ${STEPS.size}" + (st.started?.let { " · ${elapsedLabel(now - it)} elapsed" } ?: ""),
            style = MaterialTheme.typography.titleMedium,
        )
        STEPS.forEachIndexed { i, k ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) {
                    when {
                        i < cur -> Text("✓", color = Green)
                        i == cur -> CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = Green)
                        else -> Text("○", color = Mist)
                    }
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    (STATE_LABELS[k] ?: k) + if (i == cur && st.detail.isNotEmpty()) " · ${st.detail}" else "",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (i > cur) Mist else Color.White,
                )
            }
        }
    }
}

/** Big play button until this note is loaded, then a full transport with turn skips. */
@Composable
private fun NoteTransport(n: Note, player: Playback, loading: Boolean, onPlay: () -> Unit) {
    val here = player.noteId == n.id
    Surface(shape = RoundedCornerShape(20.dp), color = Raised, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            if (here) {
                Slider(
                    value = if (player.durationMs > 0) player.positionMs.toFloat() / player.durationMs else 0f,
                    onValueChange = { player.seek((it * player.durationMs).toLong()) },
                    colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Green, inactiveTrackColor = Color.White.copy(alpha = 0.2f)),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(fmtClock(player.positionMs), style = MaterialTheme.typography.labelSmall, color = Mist)
                    Text(fmtClock(player.durationMs), style = MaterialTheme.typography.labelSmall, color = Mist)
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                if (here && n.segments.isNotEmpty()) IconButton(onClick = { player.stepTurn(-1) }, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Rounded.SkipPrevious, "Previous turn", tint = Color.White, modifier = Modifier.size(32.dp))
                }
                Spacer(Modifier.width(24.dp))
                Box(
                    Modifier.size(64.dp).background(Green, CircleShape).clickable(enabled = !loading) { if (here) player.toggle() else onPlay() },
                    contentAlignment = Alignment.Center,
                ) {
                    if (loading) CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp, color = Color.Black)
                    else Icon(
                        if (here && player.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        if (here && player.playing) "Pause" else "Play recording", tint = Color.Black, modifier = Modifier.size(36.dp),
                    )
                }
                Spacer(Modifier.width(24.dp))
                if (here && n.segments.isNotEmpty()) IconButton(onClick = { player.stepTurn(1) }, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Rounded.SkipNext, "Next turn", tint = Color.White, modifier = Modifier.size(32.dp))
                }
            }
            if (!here) Text(
                "Play recording" + (n.duration?.let { " · ${durLabel(it)}" } ?: ""),
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp),
            )
        }
    }
}

@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun Turn(
    s: Segment, who: String, mode: String, playing: Boolean, picked: Boolean?,
    onPlay: () -> Unit, onHold: () -> Unit, onRename: () -> Unit,
) {
    // Tap plays (or, while picking turns to copy, picks); press and hold starts picking.
    val bg by animateColorAsState(
        when { picked == true -> Color(0xFF23402E); playing && picked == null -> Color(0xFF1B3A28); else -> Color.Transparent }, label = "turn",
    )
    val (main, sub) = turnLines(s, mode)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(bg)
            .then(if (picked == true) Modifier.border(1.dp, Green, RoundedCornerShape(16.dp)) else Modifier)
            .combinedClickable(onClick = onPlay, onLongClick = onHold, onLongClickLabel = "Pick turns to copy").padding(12.dp),
    ) {
        VoiceChip(who)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    who, style = MaterialTheme.typography.labelLarge, color = Voices.color(who),
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onRename).padding(vertical = 4.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(tsLabel(s.start), style = MaterialTheme.typography.labelSmall, color = Mist)
            }
            Text(main, style = MaterialTheme.typography.bodyMedium, color = if (playing) Color.White else Color.White.copy(alpha = 0.9f))
            sub?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp)) }
        }
    }
}
