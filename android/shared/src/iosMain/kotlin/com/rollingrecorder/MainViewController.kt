package com.rollingrecorder

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ComposeUIViewController
import platform.UIKit.UIViewController

/** The iOS app's root, called from Swift. [turnwiseUrl] comes from the app's Info.plist (set at build time). */
@Suppress("FunctionName", "unused")
fun MainViewController(turnwiseUrl: String): UIViewController = ComposeUIViewController {
    val server = remember { Server(turnwiseUrl) }
    AppTheme {
        Scaffold(containerColor = MaterialTheme.colorScheme.background) { padding ->
            val pad = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding())
            NotesScreen(server, pad, openNote = { /* the note screen is the next step */ })
        }
    }
}
