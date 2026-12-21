package com.rollingrecorder

import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import io.ktor.client.engine.darwin.DarwinHttpRequestException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import io.ktor.client.plugins.HttpRequestTimeoutException
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import org.jetbrains.skia.Image
import platform.Foundation.NSBundle
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.dataWithContentsOfFile
import platform.posix.memcpy

actual fun isUnreachable(t: Throwable): Boolean = t is DarwinHttpRequestException || t is HttpRequestTimeoutException

// The same PNG renders as the Android app, copied into the app bundle's cats/ folder by project.yml.
@OptIn(ExperimentalForeignApi::class)
private object CatArt {
    private var cache: Map<String, ImageBitmap>? = null
    fun cached() = cache
    /** One shared load, however many cat views ask at once. */
    val loading by lazy { CoroutineScope(Dispatchers.Default).async { load() } }
    fun load(): Map<String, ImageBitmap>? {
        cache?.let { return it }
        val dir = (NSBundle.mainBundle.resourcePath ?: return null) + "/cats"
        val names = NSFileManager.defaultManager.contentsOfDirectoryAtPath(dir, null).orEmpty()
            .map { it.toString() }.filter { it.endsWith(".png") }
        if (names.none { it.startsWith("frito_sit") } || names.none { it.startsWith("ramona_sit") }) return null
        return names.mapNotNull { n ->
            val bytes = NSData.dataWithContentsOfFile("$dir/$n")?.toByteArray() ?: return@mapNotNull null
            runCatching { n.removeSuffix(".png") to Image.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull()
        }.toMap().also { cache = it }
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun NSData.toByteArray(): ByteArray {
    val out = ByteArray(length.toInt())
    if (out.isNotEmpty()) out.usePinned { memcpy(it.addressOf(0), bytes, length) }
    return out
}

/** Decoding all the renders takes a while (seconds on an older iPad), so it runs off the main thread and the
 *  first screen comes up at once: an empty map means "still loading" and the cats appear a moment later. */
@Composable
actual fun rememberCatArt(): Map<String, ImageBitmap>? =
    produceState<Map<String, ImageBitmap>?>(CatArt.cached() ?: emptyMap()) {
        if (value?.isEmpty() == true) value = CatArt.loading.await()
    }.value
