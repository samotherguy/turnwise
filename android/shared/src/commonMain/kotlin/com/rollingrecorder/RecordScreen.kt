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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val Red = Color(0xFFE5484D)

/**
 * Record on the phone, or pick a file, and send it to Turnwise with a title and folder.
 * A file stays on the phone until the server has it, so a failed send (box off, no tailnet) loses nothing.
 */
@Composable
fun RecordScreen(server: Server, capture: Capture, snackbar: SnackbarHostState, padding: PaddingValues, openNote: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf<Pending?>(null) }      // the send dialog
    var progress by remember { mutableStateOf<Pair<String, Float>?>(null) }   // path being sent, fraction
    var discarding by remember { mutableStateOf<Pending?>(null) }
    val pending = remember(capture.version) { capture.pending() }

    LaunchedEffect(capture.recording) { while (capture.recording) { capture.tick(); delay(100) } }

    fun send(p: Pending, title: String, folder: String) {
        scope.launch {
            error = null
            progress = p.path to 0f
            try {
                val bytes = capture.read(p)
                val up = server.upload(bytes, p.name, p.createdSec, title, folder) { progress = p.path to it }
                capture.discard(p)
                Bus.notesVersion++
                openNote(up.id)
                launch { snackbar.showSnackbar(if (up.duplicate) "Turnwise already had this recording" else "Sent. Turnwise is transcribing it.") }
            } catch (t: Throwable) {
                error = "Not sent, still on this $thisDevice: ${errorText(t)}"
            } finally {
                progress = null
            }
        }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { PageTitle("Record") }
        item {
            Panel {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(8.dp))
                    Box(
                        Modifier.size(112.dp).clip(CircleShape).background(if (capture.recording) Red else Green)
                            .clickable {
                                error = null
                                if (capture.recording) {
                                    capture.stop()?.let { sending = it }
                                } else scope.launch {
                                    try { capture.start() } catch (t: Throwable) { error = t.message ?: errorText(t) }
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (capture.recording) Icons.Rounded.Stop else Icons.Rounded.Mic,
                            if (capture.recording) "Stop recording" else "Start recording",
                            tint = Color.Black, modifier = Modifier.size(52.dp),
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    Text(
                        if (capture.recording) fmtClock((capture.elapsedSec * 1000).toLong()) else "Tap to record",
                        style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                    )
                    Text(
                        when {
                            capture.paused -> "Paused by another app or a call. It carries on when that ends."
                            capture.recording -> "Recording. It keeps going with the screen locked."
                            else -> "The recording is sent to Turnwise when you stop."
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (capture.recording) {
                        Spacer(Modifier.height(12.dp))
                        LinearProgressIndicator(
                            progress = { capture.level }, color = Green, trackColor = Raised,
                            modifier = Modifier.fillMaxWidth(0.6f).height(6.dp).clip(RoundedCornerShape(3.dp)),
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
        item {
            TextButton(
                enabled = !capture.recording,
                onClick = {
                    error = null
                    scope.launch {
                        try { capture.pickFile()?.let { sending = it } } catch (t: Throwable) { error = errorText(t) }
                    }
                },
            ) {
                Icon(Icons.Rounded.FileUpload, null, tint = if (capture.recording) Mist else Green)
                Spacer(Modifier.width(8.dp))
                Text("Upload a recording from Files", color = if (capture.recording) Mist else Green)
            }
        }
        error?.let { item { Banner(it, error = true) } }
        if (pending.isNotEmpty()) {
            item { SectionTitle("On this $thisDevice, not sent yet") }
            items(pending, key = { it.path }) { p ->
                val sendingThis = progress?.first == p.path
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Panel)
                        .clickable(enabled = progress == null) { sending = p }.padding(14.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(p.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                            Text("${epochLabel(p.createdSec.toDouble())} · ${sizeLabel(p.sizeBytes)}", style = MaterialTheme.typography.bodySmall)
                        }
                        if (!sendingThis) {
                            TextButton(enabled = progress == null, onClick = { discarding = p }) { Text("Delete", color = Mist) }
                            TextButton(enabled = progress == null, onClick = { sending = p }) { Text("Send", color = Green) }
                        }
                    }
                    if (sendingThis) {
                        Spacer(Modifier.height(8.dp))
                        val f = progress?.second ?: 0f
                        Text(if (f >= 1f) "Sent, waiting for Turnwise…" else "Sending ${(f * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(progress = { f }, color = Green, trackColor = Raised, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }

    sending?.let { p ->
        SendDialog(p, server, onDismiss = { sending = null }) { title, folder -> sending = null; send(p, title, folder) }
    }
    discarding?.let { p ->
        ConfirmDialog(
            "Delete this recording?", "It has not been sent to Turnwise, so it will be gone for good.", "Delete", true,
            { discarding = null },
        ) { capture.discard(p); discarding = null }
    }
}

@Composable
private fun SendDialog(p: Pending, server: Server, onDismiss: () -> Unit, onSend: (title: String, folder: String) -> Unit) {
    var title by remember { mutableStateOf("") }
    var folder by remember { mutableStateOf("") }
    var picking by remember { mutableStateOf(false) }
    if (picking) {
        FolderDialog(folder, { picking = false }, server::folders, title = "Send to folder") { folder = it; picking = false }
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = Raised,
        title = { Text("Send to Turnwise", style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("${epochLabel(p.createdSec.toDouble())} · ${sizeLabel(p.sizeBytes)}", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    title, { title = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text("Title") }, placeholder = { Text("Leave empty and Turnwise names it") },
                )
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { picking = true }.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Folder, null, tint = Mist)
                    Spacer(Modifier.width(10.dp))
                    Text(folder.ifBlank { "No folder" }, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Text("Change", color = Green, style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSend(title.trim(), folder) }) { Text("Send", color = Green) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Later", color = Mist) } },
    )
}

private fun sizeLabel(bytes: Long): String = when {
    bytes >= 1_000_000 -> "${bytes / 100_000 / 10.0} MB"
    else -> "${(bytes / 1000).coerceAtLeast(1)} KB"
}
