package com.rollingrecorder

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

// Layout for windows bigger than a phone: iPad, Mac, and whatever size they are dragged to.

/** From this width the tabs are a rail on the left instead of a bar at the bottom. */
val RAIL_FROM = 600.dp

/** From this width Notes and Ask show their list beside the open note or chat. */
val TWO_PANES_FROM = 800.dp

/** Text wider than this is hard to read, so a wide screen gets a centred column. */
val COLUMN_MAX = 720.dp

/** A header narrower than this (the list beside a note on a smaller iPad) has no room for the cats. */
val CATS_FROM = 330.dp

/** Whether the screen is the first one in a detail pane: its list is beside it, so there is nothing to go back to. */
val LocalPaneRoot = staticCompositionLocalOf { false }

/** What the app calls the thing it runs on, in sentences like "Kept on this phone": "phone", "iPad" or "Mac". */
expect val thisDevice: String

/** Side margins that centre a column of at most [COLUMN_MAX] in [width]; the list still scrolls from edge to edge. */
fun columnPadding(width: Dp, top: Dp, bottom: Dp): PaddingValues {
    val side = maxOf(16.dp, (width - COLUMN_MAX) / 2)
    return PaddingValues(start = side, end = side, top = top, bottom = bottom)
}

/** The side margin in [this], never less than a phone's. */
fun PaddingValues.side(): Dp = maxOf(16.dp, calculateStartPadding(LayoutDirection.Ltr))
