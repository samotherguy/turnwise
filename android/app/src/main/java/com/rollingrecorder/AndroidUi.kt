package com.rollingrecorder

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Android-only pieces of the UI kit; the shared ones are in the shared module's Ui.kt.

/** Existing folders, a new one, or none. Calls [onPick] with "" for no folder. */
@Composable
fun FolderDialog(current: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    var folders by remember { mutableStateOf<List<String>?>(null) }
    var naming by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { folders = runCatching { Api.folders().keys.filter { it.isNotBlank() }.sorted() }.getOrDefault(emptyList()) }
    if (naming) {
        PromptDialog("New folder", "", onDismiss, { if (it.isNotBlank()) onPick(it.trim()) else onDismiss() }, placeholder = "Folder name")
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = Raised,
        title = { Text("Move to folder", style = MaterialTheme.typography.titleMedium) },
        text = {
            Column {
                (folders ?: emptyList()).forEach { f ->
                    TextButton(onClick = { onPick(f) }, modifier = Modifier.fillMaxWidth()) {
                        Text(if (f == current) "$f  ✓" else f, color = Color.White, modifier = Modifier.fillMaxWidth())
                    }
                }
                TextButton(onClick = { naming = true }, modifier = Modifier.fillMaxWidth()) { Text("New folder…", color = Green, modifier = Modifier.fillMaxWidth()) }
                TextButton(onClick = { onPick("") }, modifier = Modifier.fillMaxWidth()) { Text("No folder", color = Mist, modifier = Modifier.fillMaxWidth()) }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = Mist) } },
    )
}

fun clock(ms: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))

/** "Clip_2026-10-27_1030_58min.m4a" reads as "27 Oct 10:30"; anything else is shown as named. */
fun clipTitle(name: String): String {
    val m = Regex("""(\d{4})-(\d{2})-(\d{2})_(\d{2})(\d{2})""").find(name) ?: return name.removeSuffix(".m4a")
    val (y, mo, d, h, mi) = m.destructured
    return runCatching {
        SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(SimpleDateFormat("yyyy-MM-dd HHmm", Locale.US).parse("$y-$mo-$d $h$mi")!!)
    }.getOrDefault(name.removeSuffix(".m4a"))
}

fun granted(context: Context, permission: String): Boolean =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

fun openUrl(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (_: ActivityNotFoundException) {
    }
}

fun shareClip(context: Context, uri: Uri) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "audio/mp4"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, "Share clip"))
}
