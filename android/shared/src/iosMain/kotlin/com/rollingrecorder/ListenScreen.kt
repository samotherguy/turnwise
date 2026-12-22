package com.rollingrecorder

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import platform.Foundation.NSDate
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUserDomainMask
import platform.Foundation.timeIntervalSince1970

private fun nowMs() = (NSDate().timeIntervalSince1970 * 1000).toLong()
private val WINDOWS = listOf(1, 2, 4, 6)

@OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
/** The iPhone's Listen tab: the always-on buffer, find a stretch in it, preview, keep or send it. */
@Composable
fun ListenScreen(
    server: Server, ui: ListenUi, preview: IosClipPlayer, snackbar: SnackbarHostState, padding: PaddingValues,
    openNote: (String) -> Unit,
) {
    val l = IosListener
    val scope = rememberCoroutineScope()
    val now by produceState(nowMs()) { while (true) { value = nowMs(); delay(1_000) } }
    val chunks by produceState(emptyList<Blocks.Span>(), l.tick) { value = l.chunks() }
    val spans = remember(chunks, l.live) { chunks + listOfNotNull(l.live) }
    var busy by remember { mutableStateOf(false) }
    var hours by remember { mutableStateOf(l.windowHours) }
    LaunchedEffect(preview.playing) { while (preview.playing) { preview.tick(); delay(100) } }

    // Renders the selection a moment after it stops changing, so the preview follows the handles.
    LaunchedEffect(ui.sel) {
        val s = ui.sel ?: run { if (preview.title == "Selection") preview.unload(); return@LaunchedEffect }
        delay(500)
        ui.rendering = true
        val path = "${NSTemporaryDirectory()}preview_${++ui.renderSeq}.m4a"
        try {
            l.cut(s.first, s.last, path)
            preview.load(path, "Selection")
        } catch (t: Throwable) {
            if (t !is CancellationException) snackbar.showSnackbar("Could not preview: ${t.message}")
        } finally { ui.rendering = false }
    }

    fun keep(send: Boolean) {
        val s = ui.sel ?: return
        if (busy) return
        busy = true
        scope.launch {
            try {
                val created = s.first / 1000
                val name = "Listen ${clock(s.first)}–${clock(s.last)}.m4a"
                if (send) {
                    val tmp = "${NSTemporaryDirectory()}send_$created.m4a"
                    l.cut(s.first, s.last, tmp)
                    val up = server.upload(readBytes(tmp), name, created, "", "") {}
                    NSFileManager.defaultManager.removeItemAtPath(tmp, null)
                    openNote(up.id)
                    if (up.duplicate) snackbar.showSnackbar("Turnwise already had this stretch")
                } else {
                    val docs = NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true).first() as String
                    NSFileManager.defaultManager.createDirectoryAtPath("$docs/pending", true, null, null)
                    val ms = l.cut(s.first, s.last, "$docs/pending/${created}__$name")
                    snackbar.showSnackbar("Kept on this $thisDevice (${fmtDur(ms)}). It is under Record, ready to send.")
                }
            } catch (t: Throwable) {
                if (t !is CancellationException) snackbar.showSnackbar("Could not ${if (send) "send" else "keep"} it: ${t.message}")
            }
            busy = false
        }
    }

    val oldest = spans.minOfOrNull { it.startMs }
    val audioMs = spans.sumOf { it.endMs - it.startMs }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            ListenHero(
                status = l.status,
                subtitle = if (oldest == null) "Nothing buffered yet" else "Last $hours h kept · ${fmtDur(audioMs)} since ${clock(oldest)}",
                detail = l.error?.takeIf { l.status != Status.RECORDING },
                onStart = { scope.launch { runCatching { l.start() }.onFailure { snackbar.showSnackbar(it.message ?: "Could not start listening") } } },
                onStop = { l.stop() },
            )
        }
        item {
            FindTheMoment(
                ui, spans, now, preview, busy,
                saveLabel = "Keep",
                onSave = { keep(send = false) },
                onSend = { keep(send = true) },
            )
        }
        item {
            Panel {
                SectionTitle("Keep the last")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WINDOWS.forEach { h -> Pill("$h h", hours == h) { hours = h; l.windowHours = h } }
                }
                Text(
                    "About 30 MB an hour. Older audio is deleted as new audio comes in.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    if (onMac) "Listening carries on behind other windows. It stops if you quit Turnwise or the Mac goes to " +
                        "sleep; opening Turnwise starts it again."
                    else "Listening carries on with the screen locked and after a call. It stops if you swipe Turnwise " +
                        "away or restart the $thisDevice; opening Turnwise starts it again. Nothing is recorded during a call.",
                    style = MaterialTheme.typography.bodySmall, color = Mist,
                )
            }
        }
    }
}

