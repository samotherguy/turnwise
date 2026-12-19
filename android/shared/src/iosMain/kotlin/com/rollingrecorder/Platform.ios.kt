package com.rollingrecorder

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap
import io.ktor.client.engine.darwin.DarwinHttpRequestException
import io.ktor.client.plugins.HttpRequestTimeoutException

actual fun isUnreachable(t: Throwable): Boolean = t is DarwinHttpRequestException || t is HttpRequestTimeoutException

// The sprite renders are Android assets for now; the drawn cats stand in on iOS.
@Composable
actual fun rememberCatArt(): Map<String, ImageBitmap>? = null
