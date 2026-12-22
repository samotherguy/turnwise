package com.rollingrecorder

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * The notes list as the iOS app shows it: search, by date or by folder, newest first.
 * Same rows and grouping as Android's NotesTab, without the phone's recorder, uploads and on-device notes (not in step one).
 */
@Composable
fun NotesScreen(server: Backend, prefs: Prefs, padding: PaddingValues, openNote: (String) -> Unit, selected: String? = null, top: @Composable () -> Unit = {}) {
    var q by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var view by rememberSaveable { mutableStateOf(prefs.notesView) }
    LaunchedEffect(q) { delay(250); query = q.trim() }

    val notes = rememberPolled("notes|$query|${Bus.notesVersion}", cacheKey = "notes|$query", every = { list -> if (list.any { it.status.busy }) 3_000L else null }) {
        (if (query.isEmpty()) server.notes() else server.search(query)).also { if (query.isEmpty()) Voices.learn(it) }
    }
    val settings = rememberPolled("server-settings") { server.settings() }

    LazyColumn(
        Modifier.fillMaxSize(), state = rememberLazyListState(),
        contentPadding = PaddingValues(
            start = padding.calculateLeftPadding(LayoutDirection.Ltr),
            end = padding.calculateRightPadding(LayoutDirection.Ltr),
            top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Brand() }
        item { top() }
        val diar = settings.value?.text("diarization")
        if (diar != null && diar != "ok") item { Banner("Speaker detection is off: $diar. See Settings.") }
        item {
            TextField(
                q, { q = it },
                placeholder = { Text("Search transcripts") },
                leadingIcon = { Icon(Icons.Rounded.Search, null, tint = Mist) },
                trailingIcon = { if (q.isNotEmpty()) IconButton(onClick = { q = "" }) { Icon(Icons.Rounded.Close, "Clear search", tint = Mist) } },
                singleLine = true, shape = CircleShape,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Raised, unfocusedContainerColor = Raised,
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (query.isEmpty()) item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("date" to "By date", "folder" to "By folder").forEach { (v, l) -> Pill(l, view == v) { view = v; prefs.notesView = v } }
            }
        }
        notes.error?.let { item { Banner(it, error = true) } }
        val list = notes.value
        when {
            list == null -> item { Text("Loading…", style = MaterialTheme.typography.bodySmall) }
            list.isEmpty() -> item {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(top = 24.dp)) {
                    Duo(if (query.isNotEmpty()) Mood.THINK else Mood.SLEEP, Modifier.width(200.dp), caption = true)
                    Spacer(Modifier.height(16.dp))
                    Text(if (query.isNotEmpty()) "No matches." else "No notes yet.", style = MaterialTheme.typography.bodySmall)
                }
            }
            query.isNotEmpty() -> items(list, key = { it.id }) { NoteRow(it, showDate = true, showFolder = true, selected = it.id == selected) { openNote(it.id) } }
            else -> {
                val groups = list.groupBy { if (view == "folder") it.folder else dayLabel(it.created) }
                val keys = if (view == "folder") groups.keys.sortedWith(compareBy({ it.isEmpty() }, { it.lowercase() })) else groups.keys.toList()
                keys.forEach { k ->
                    val ns = groups.getValue(k)
                    item(key = "h-$k") {
                        Text(
                            "${if (view == "folder" && k.isEmpty()) "No folder" else k} · ${ns.size}",
                            style = MaterialTheme.typography.labelSmall, color = Mist,
                            modifier = Modifier.padding(top = 12.dp, start = 4.dp),
                        )
                    }
                    items(ns, key = { it.id }) { NoteRow(it, showDate = view == "folder", showFolder = view != "folder", selected = it.id == selected) { openNote(it.id) } }
                }
            }
        }
    }
}
