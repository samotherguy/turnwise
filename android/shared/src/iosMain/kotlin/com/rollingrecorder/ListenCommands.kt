package com.rollingrecorder

import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch

/**
 * The bridge to the Home Screen widget, the Control Center button and the Lock Screen Live Activity,
 * called from Swift (TurnwiseApp.swift), which owns WidgetKit and ActivityKit. Start arrives as an
 * audio-recording App Intent that iOS runs inside the app, even in the background; Stop arrives as a
 * notification from the widget.
 */
object ListenCommands {
    /** Set from Swift: told whether listening is on, so the widget and control can show it. */
    var onState: ((Boolean) -> Unit)? = null

    fun start() { MainScope().launch { runCatching { IosListener.start() } } }

    fun stop() = IosListener.stop()

    val listening: Boolean get() = IosListener.status != Status.STOPPED

    /** True once the microphone is actually being written to disk. */
    val recording: Boolean get() = IosListener.status == Status.RECORDING

    private var watching = false

    /** Starts telling onState about changes. Called once from Swift, with or without a window. */
    fun startWatching() {
        if (watching) return
        watching = true
        MainScope().launch { snapshotFlow { IosListener.status != Status.STOPPED }.collect { onState?.invoke(it) } }
    }
}
