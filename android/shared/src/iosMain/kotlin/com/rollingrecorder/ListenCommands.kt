package com.rollingrecorder

import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch

/**
 * The bridge to the Home Screen widget and the Control Center button, called from Swift
 * (TurnwiseApp.swift), which owns WidgetKit. Start opens the app with a turnwise://listen/start link;
 * Stop arrives as a notification from the widget while the app is listening in the background.
 */
object ListenCommands {
    /** Set from Swift: told whether listening is on, so the widget and control can show it. */
    var onState: ((Boolean) -> Unit)? = null

    fun start() { MainScope().launch { runCatching { IosListener.start() } } }

    fun stop() = IosListener.stop()

    val listening: Boolean get() = IosListener.status != Status.STOPPED

    internal suspend fun watch() {
        snapshotFlow { IosListener.status != Status.STOPPED }.collect { onState?.invoke(it) }
    }
}
