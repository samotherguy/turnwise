package com.rollingrecorder

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

actual val thisDevice: String = "phone"

actual fun isUnreachable(t: Throwable): Boolean =
    t is UnknownHostException || t is ConnectException || t is SocketTimeoutException || t.cause?.let(::isUnreachable) == true

// The app assets under cats/ (PNG renders made by ~/cats-art/gen.py).
private object CatArt {
    private var cache: Map<String, ImageBitmap>? = null
    fun load(context: Context): Map<String, ImageBitmap>? {
        cache?.let { return it }
        val am = context.assets
        val names = runCatching { am.list("cats")?.filter { it.endsWith(".png") } }.getOrNull().orEmpty()
        if (names.none { it.startsWith("frito_sit") } || names.none { it.startsWith("ramona_sit") }) return null
        return names.associate { n -> n.removeSuffix(".png") to am.open("cats/$n").use { BitmapFactory.decodeStream(it).asImageBitmap() } }.also { cache = it }
    }
}

@Composable
actual fun rememberCatArt(): Map<String, ImageBitmap>? {
    val context = LocalContext.current
    return remember { CatArt.load(context) }
}
