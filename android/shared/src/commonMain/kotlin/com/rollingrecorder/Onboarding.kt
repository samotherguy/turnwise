package com.rollingrecorder

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** The address the store builds open on, so the last page can say the notes there are made up. */
const val DEMO_SERVER = "https://turnwise-demo.tutp.workers.dev"

private class Page(val mood: Mood, val title: String, val body: String)

/**
 * First run, on both phones: what Turnwise does, in five pages, then the app. [keyboardHow] says how to
 * switch the dictation keyboard on, which differs by phone; null leaves that page out. [server] is the address the app will talk to.
 */
@Composable
fun Onboarding(keyboardHow: String?, server: String, onDone: () -> Unit) {
    val demo = server.trimEnd('/') == DEMO_SERVER
    val pages = remember(keyboardHow, demo) {
        listOfNotNull(
            Page(Mood.CHAT, "Who said what, turn by turn",
                "Turnwise writes down your meetings speaker by speaker, in Hindi, English or both mixed together, " +
                    "with a summary and action items for each one."),
            Page(Mood.LISTEN, "Record, or just listen",
                "Tap Record for a meeting. Or switch on Listen: it keeps the last few hours on your $thisDevice, so you can " +
                    "send a conversation after it happened. Older audio is deleted as new audio comes in."),
            Page(Mood.THINK, "Ask your meetings",
                "Ask a question and get an answer drawn from all your recordings, with a link to the moment it was said."),
            keyboardHow?.let { Page(Mood.LISTEN, "Talk instead of typing",
                "The Turnwise keyboard turns what you say into tidy text, in any app. $it") },
            Page(Mood.SLEEP, if (demo) "You're on the demo" else "You're all set",
                if (demo) "The notes you'll see first are made-up demo meetings, so you can look around. Turnwise " +
                    "transcribes on a server you run yourself. If you have one, put its address in Settings."
                else "Turnwise will talk to your server. You can change its address in Settings at any time."),
        )
    }
    var i by remember { mutableIntStateOf(0) }
    val last = i == pages.lastIndex
    Box(Modifier.fillMaxSize().background(Ink).safeDrawingPadding().padding(horizontal = 24.dp)) {
        if (!last) TextButton(onClick = onDone, modifier = Modifier.align(Alignment.TopEnd)) { Text("Skip", color = Mist) }
        AnimatedContent(
            i,
            transitionSpec = { (slideInHorizontally(tween(220)) { it / 6 } + fadeIn(tween(220))) togetherWith fadeOut(tween(120)) },
            modifier = Modifier.align(Alignment.Center),
            label = "onboarding",
        ) { n ->
            val p = pages[n]
            Column(Modifier.widthIn(max = 480.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Duo(p.mood, Modifier.fillMaxWidth(0.8f))
                Spacer(Modifier.height(32.dp))
                Text(p.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold,
                    color = Color.White, textAlign = TextAlign.Center)
                Spacer(Modifier.height(12.dp))
                Text(p.body, style = MaterialTheme.typography.bodyLarge, color = Mist, textAlign = TextAlign.Center)
            }
        }
        Column(Modifier.align(Alignment.BottomCenter).widthIn(max = 480.dp).fillMaxWidth().padding(bottom = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pages.indices.forEach { k ->
                    Box(Modifier.size(if (k == i) 10.dp else 8.dp).clip(CircleShape).background(if (k == i) Green else Raised))
                }
            }
            Spacer(Modifier.height(20.dp))
            Button(
                onClick = { if (last) onDone() else i++ },
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(26.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Color.Black),
            ) { Text(if (last) "Get started" else "Next", fontWeight = FontWeight.SemiBold) }
        }
    }
}
