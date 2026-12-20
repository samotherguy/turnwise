package com.rollingrecorder

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Notes
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ComposeUIViewController
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import platform.UIKit.UIViewController

/** Where the iOS app is: a tab at the bottom of the stack, screens pushed over it. */
private sealed interface Screen {
    data class NoteS(val id: String, val atSec: Double? = null) : Screen
    data class ChatsS(val note: String) : Screen
    data class ChatS(val id: String) : Screen
}

private const val TAB_NOTES = 0
private const val TAB_RECORD = 1
private const val TAB_ASK = 2
private const val TAB_SETTINGS = 3
private const val TAB_LISTEN = 4

/**
 * The iOS app's root, called from Swift. The addresses are written into the app at build time from
 * android/local.properties; Settings can change the server address afterwards.
 */
@Suppress("FunctionName", "unused")
fun MainViewController(turnwiseUrl: String, wakerUrl: String): UIViewController = ComposeUIViewController {
    val prefs = remember { IosPrefs(turnwiseUrl, wakerUrl) }
    var url by remember { mutableStateOf(prefs.turnwiseUrl) }
    val server = remember(url) { Server(url) }
    remember { Waker.configure({ prefs.turnwiseUrl }, { prefs.wakerUrl }) }
    val player = remember { IosPlayer() }
    val capture = remember { IosCapture() }
    val preview = remember { IosClipPlayer() }
    val listenUi = remember { ListenUi() }
    // Listening was on when the app last ran: iOS cannot restart it by itself, so opening the app does.
    LaunchedEffect(Unit) { IosListener.resumeIfWanted() }
    val snackbar = remember { SnackbarHostState() }
    val stack = remember { mutableStateListOf<Screen>() }
    // Listen is home, as on Android: it works offline.
    var tab by remember { mutableIntStateOf(TAB_LISTEN) }
    val saveable = rememberSaveableStateHolder()
    val scope = rememberCoroutineScope()
    LaunchedEffect(player.playing) { while (player.playing) { player.tick(); delay(100) } }

    fun push(s: Screen) { stack.add(s) }
    fun pop() { if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex) }

    var onboarded by remember { mutableStateOf(prefs.onboarded) }
    AppTheme {
        if (!onboarded) {
            Onboarding(
                keyboardHow = "Add it in the Settings app under General, Keyboard, Keyboards, and allow full access, then switch to it with the globe key.",
                server = prefs.turnwiseUrl,
            ) { prefs.onboarded = true; onboarded = true }
            return@AppTheme
        }
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
              Column {
                // Hidden on the note being played: its own transport is on screen.
                if ((stack.lastOrNull() as? Screen.NoteS)?.id != player.note?.id) MiniPlayer(player) { id, at -> push(Screen.NoteS(id, at)) }
                NavigationBar(containerColor = Panel) {
                    // The Android app's order, with Record where Android has Clips (iOS has no clip library).
                    listOf(Triple("Listen", Icons.Rounded.GraphicEq, TAB_LISTEN), Triple("Notes", Icons.Rounded.Notes, TAB_NOTES), Triple("Ask", Icons.AutoMirrored.Rounded.Chat, TAB_ASK), Triple("Record", Icons.Rounded.Mic, TAB_RECORD), Triple("Settings", Icons.Rounded.Settings, TAB_SETTINGS))
                        .forEach { (label, icon, i) ->
                            NavigationBarItem(
                                selected = tab == i && stack.isEmpty(),
                                onClick = { stack.clear(); tab = i },
                                icon = { Icon(icon, null) }, label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = Color.Black, selectedTextColor = Color.White,
                                    indicatorColor = Green, unselectedIconColor = Mist, unselectedTextColor = Mist,
                                ),
                            )
                        }
                }
              }
            },
        ) { padding ->
            val pad = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 24.dp)
            val target: Any = stack.lastOrNull() ?: tab
            Box(Modifier.fillMaxSize()) {
                AnimatedContent(
                    target,
                    transitionSpec = {
                        if (targetState is Screen) (slideInHorizontally(tween(220)) { it / 6 } + fadeIn(tween(220))) togetherWith fadeOut(tween(120))
                        else fadeIn(tween(200)) togetherWith fadeOut(tween(150))
                    },
                    label = "screen",
                ) { t ->
                    saveable.SaveableStateProvider("$url|$t") {
                        when (t) {
                            is Screen.NoteS -> NoteScreen(
                                t.id, t.atSec, server, player, snackbar, pad, back = ::pop,
                                openChats = { push(Screen.ChatsS(it)) },
                                openNote = { push(Screen.NoteS(it)) },
                                share = ::shareFile,
                            )
                            is Screen.ChatsS -> ChatsScreen(t.note, server, snackbar, pad, back = ::pop, openChat = { push(Screen.ChatS(it)) })
                            is Screen.ChatS -> ChatScreen(
                                t.id, server, player, snackbar, padding, back = ::pop,
                                openNote = { id, at -> push(Screen.NoteS(id, at)) },
                                openChat = { pop(); push(Screen.ChatS(it)) },
                            )
                            TAB_LISTEN -> ListenScreen(server, listenUi, preview, snackbar, pad, openNote = { push(Screen.NoteS(it)) })
                            TAB_RECORD -> RecordScreen(server, capture, snackbar, pad, openNote = { push(Screen.NoteS(it)) })
                            TAB_ASK -> ChatsScreen(null, server, snackbar, pad, back = null, openChat = { push(Screen.ChatS(it)) })
                            TAB_SETTINGS -> ClientSettingsScreen(server, prefs, pad, onServerChanged = { PollCache.clear(); player.unload(); url = it }, extra = { DictationPanel() })
                            else -> NotesScreen(server, prefs, pad, openNote = { push(Screen.NoteS(it)) })
                        }
                    }
                }
                // Same banner as Android: a wake in progress, or the box is off with a Wake button.
                val wakeMod = Modifier.padding(top = padding.calculateTopPadding() + 8.dp, start = 16.dp, end = 16.dp)
                val phase = Waker.phase
                if (phase != null) Box(wakeMod) { Banner(phase) }
                else if (Waker.serverOff) Row(
                    wakeMod.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Raised).padding(start = 14.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Turnwise server is off", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { scope.launch { Waker.wakeAndWait() } }) { Text("Wake", color = Green) }
                }
                // Lists scroll under a solid status bar, not through the clock.
                Box(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(Ink))
            }
        }
    }
}
