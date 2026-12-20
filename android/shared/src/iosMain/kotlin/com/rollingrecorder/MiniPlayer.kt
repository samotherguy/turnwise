package com.rollingrecorder

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** The bar above the tabs while a note is loaded, like Android's: who is talking, play/pause and turn skips. */
@Composable
fun MiniPlayer(player: IosPlayer, onOpen: (String, Double) -> Unit) {
    val n = player.note ?: return
    val seg = n.segments.getOrNull(player.turnIndex())
    val who = seg?.let { n.speakerName(it.speaker) }
    Surface(color = Raised, modifier = Modifier.fillMaxWidth().clickable { onOpen(n.id, player.positionMs / 1000.0) }) {
        Column {
            Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (who != null) VoiceChip(who, 40.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(n.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (seg != null) "$who · ${seg.hinglish ?: seg.text}" else "${fmtClock(player.positionMs)} / ${fmtClock(player.durationMs)}",
                        style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (n.segments.isNotEmpty()) IconButton(onClick = { player.stepTurn(-1) }) { Icon(Icons.Rounded.SkipPrevious, "Previous turn", tint = Color.White) }
                IconButton(onClick = { player.toggle() }) {
                    Icon(if (player.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (player.playing) "Pause" else "Play", tint = Color.White, modifier = Modifier.size(32.dp))
                }
                if (n.segments.isNotEmpty()) IconButton(onClick = { player.stepTurn(1) }) { Icon(Icons.Rounded.SkipNext, "Next turn", tint = Color.White) }
                IconButton(onClick = { player.unload() }) { Icon(Icons.Rounded.Close, "Close player", tint = Mist) }
            }
            val f = if (player.durationMs > 0) player.positionMs.toFloat() / player.durationMs else 0f
            Box(Modifier.fillMaxWidth().height(2.dp).background(Color.White.copy(alpha = 0.15f))) {
                Box(Modifier.fillMaxWidth(f.coerceIn(0f, 1f)).height(2.dp).background(Green))
            }
        }
    }
}
