package com.rollingrecorder

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Last good response per screen, so revisiting paints at once while the fresh copy loads. */
object PollCache {
    private val map = mutableMapOf<String, Any?>()
    operator fun get(key: String): Any? = map[key]
    operator fun set(key: String, value: Any?) { map[key] = value }
    fun clear() = map.clear()
}

/** Bumped when the notes list must reload (upload, delete, rename). */
object Bus {
    var notesVersion by mutableIntStateOf(0)
    /** Bumped when a chat is made, renamed by its first question or deleted: on a wide screen the list is beside it. */
    var chatsVersion by mutableIntStateOf(0)
}

@Composable
fun Brand() = BoxWithConstraints {
    val cats = maxWidth >= CATS_FROM
    Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp)) {
        Box(Modifier.size(36.dp).background(Brush.linearGradient(listOf(Color(0xFF2EE37A), Color(0xFF0E8F3C))), CircleShape), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.GraphicEq, null, tint = Color.Black, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(12.dp))
        Text("Turnwise", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.weight(1f))
        if (cats) Duo(Mood.CHAT, Modifier.width(150.dp), celebrate = Bus.notesVersion, caption = true)
    }
}

@Composable
fun NoteRow(n: NoteSummary, showDate: Boolean, showFolder: Boolean, selected: Boolean = false, onClick: () -> Unit) {
    val st = n.status.state
    val grad = TILE_GRADIENTS[(n.id.hashCode() and 0x7fffffff) % TILE_GRADIENTS.size]
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(if (selected) Raised else Color.Transparent).clickable(onClick = onClick).padding(vertical = 8.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)).background(Brush.linearGradient(grad)), contentAlignment = Alignment.Center) {
            when {
                st == "error" -> Icon(Icons.Rounded.ErrorOutline, null, tint = Color.White)
                n.status.busy -> CircularProgressIndicator(Modifier.size(24.dp), color = Color.White, strokeWidth = 2.dp)
                else -> Icon(Icons.Rounded.GraphicEq, null, tint = Color.White)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(n.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val sub = listOfNotNull(
                if (showDate) dateTimeLabel(n.created) else timeLabel(n.created),
                durLabel(n.duration).ifEmpty { null },
                n.folder.takeIf { showFolder && it.isNotEmpty() },
                n.speakers.takeIf { it.isNotEmpty() }?.joinToString(", "),
            ).joinToString(" · ")
            Text(sub, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            n.snippet?.let { Text(it.replace("**", "").lineSequence().first(), style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.8f), maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
        if (isPhoneNote(n.id)) {
            Spacer(Modifier.width(8.dp))
            Surface(shape = CircleShape, color = Color(0xFF2A2A3A)) { Text("On phone", style = MaterialTheme.typography.labelSmall, color = Mist, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) }
        }
        if (st != "done") {
            Spacer(Modifier.width(8.dp))
            Surface(shape = CircleShape, color = if (st == "error") Color(0xFF3A1A1A) else Color(0xFF1B3A28)) {
                Text(
                    STATE_LABELS[st] ?: st, style = MaterialTheme.typography.labelSmall,
                    color = if (st == "error") Color(0xFFFF9B9B) else Green,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
        }
    }
}

