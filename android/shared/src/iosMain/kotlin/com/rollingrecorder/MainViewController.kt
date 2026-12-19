package com.rollingrecorder

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ComposeUIViewController
import kotlinx.coroutines.delay
import platform.UIKit.UIViewController

/** Where the iOS app is: the notes list at the bottom of the stack, screens pushed over it. */
private sealed interface Screen {
    data class NoteS(val id: String) : Screen
}

/** The iOS app's root, called from Swift. [turnwiseUrl] is written into the app at build time from android/local.properties. */
@Suppress("FunctionName", "unused")
fun MainViewController(turnwiseUrl: String): UIViewController = ComposeUIViewController {
    val server = remember { Server(turnwiseUrl) }
    val player = remember { IosPlayer() }
    val snackbar = remember { SnackbarHostState() }
    val stack = remember { mutableStateListOf<Screen>() }
    val saveable = rememberSaveableStateHolder()
    LaunchedEffect(player.playing) { while (player.playing) { player.tick(); delay(100) } }

    AppTheme {
        Scaffold(snackbarHost = { SnackbarHost(snackbar) }, containerColor = MaterialTheme.colorScheme.background) { padding ->
            val pad = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding())
            val target: Any = stack.lastOrNull() ?: "notes"
            AnimatedContent(
                target,
                transitionSpec = {
                    if (targetState is Screen) (slideInHorizontally(tween(220)) { it / 6 } + fadeIn(tween(220))) togetherWith fadeOut(tween(120))
                    else fadeIn(tween(200)) togetherWith fadeOut(tween(150))
                },
                label = "screen",
            ) { t ->
                saveable.SaveableStateProvider(t.toString()) {
                    when (t) {
                        is Screen.NoteS -> NoteScreen(
                            t.id, null, server, player, snackbar, pad,
                            back = { stack.removeAt(stack.lastIndex) },
                            openChats = { /* Ask comes in a later step */ },
                            openNote = { stack.add(Screen.NoteS(it)) },
                        )
                        else -> NotesScreen(server, pad, openNote = { stack.add(Screen.NoteS(it)) })
                    }
                }
            }
            // Content scrolls under the status bar; keep the clock readable.
            Box(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(MaterialTheme.colorScheme.background.copy(alpha = 0.92f)))
        }
    }
}
