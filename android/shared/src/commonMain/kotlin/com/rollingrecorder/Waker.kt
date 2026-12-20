package com.rollingrecorder

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.request
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpMethod
import io.ktor.http.isSuccess
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/**
 * The always-on phone that can wake (and shut down) the Turnwise box.
 * Direct-first: the app talks to the box itself and only asks the waker when Turnwise does not answer.
 * Reads never wake the box (the recorder is used offline); only the Wake button and explicit sends do.
 */
object Waker {
    private const val WAKE_WAIT_MS = 150_000L

    private var turnwiseUrl: () -> String = { "" }
    private var wakerUrl: () -> String = { "" }

    /** Where to find the box and the waker; read on every call, so a changed setting applies at once. */
    fun configure(turnwise: () -> String, waker: () -> String) { turnwiseUrl = turnwise; wakerUrl = waker }

    private val base get() = wakerUrl().trim().trimEnd('/')
    val configured get() = base.startsWith("http")

    /** Banner text while a wake is in progress, null when idle. */
    var phase by mutableStateOf<String?>(null)
        private set

    /** True once the waker has confirmed the box is off; screens show a banner with a Wake button instead of waking it. */
    var serverOff by mutableStateOf(false)
        private set
    private val lock = Mutex()
    private var cached: Pair<Double, Status>? = null

    data class Status(val server: Boolean, val llm: Boolean)

    private val http = HttpClient {
        expectSuccess = false
        install(HttpTimeout)
    }

    private suspend fun call(method: HttpMethod, path: String, timeoutMs: Long = 5_000): String {
        if (!configured) throw IOException("Set the waker address in Settings")
        val r = http.request("$base$path") {
            this.method = method
            timeout { connectTimeoutMillis = timeoutMs; requestTimeoutMillis = timeoutMs }
        }
        if (!r.status.isSuccess()) throw IOException("Waker answered ${r.status.value}")
        return r.bodyAsText()
    }

    private fun obj(text: String) = Json.parseToJsonElement(text).jsonObject

    suspend fun status(): Status = obj(call(HttpMethod.Get, "/status")).let { Status(it.text("server") == "true", it.text("llm") == "true") }
        .also { cached = nowSec() to it; serverOff = !it.server }

    /** Status at most 10 s old, so a screen retrying with backoff does not hammer the waker. Null if the waker is unreachable. */
    private suspend fun statusCached(): Status? {
        cached?.let { (at, st) -> if (nowSec() - at < 10) return st }
        return runCatching { status() }.getOrNull()
    }

    suspend fun wake(llm: Boolean = false) { call(HttpMethod.Post, if (llm) "/wake/llm" else "/wake") }

    /** Null on success, otherwise the waker's own error text. */
    suspend fun off(llm: Boolean = false): String? {
        val o = obj(call(HttpMethod.Post, if (llm) "/off/llm" else "/off", 30_000))
        if (o.text("ok") == "true") {
            if (!llm) { serverOff = true; cached = null }
            return null
        }
        return (o.text("error") ?: "").ifBlank { o.text("output") ?: "" }.ifBlank { "shutdown failed" }
    }

    /** Does Turnwise itself answer (not just the box's SSH)? Short timeouts: a cold box costs seconds, not 20 s. */
    private suspend fun turnwiseUp(): Boolean = runCatching {
        val url = turnwiseUrl().trim().trimEnd('/')
        http.request("$url/api/me") { timeout { connectTimeoutMillis = 4_000; requestTimeoutMillis = 4_000 } }.status.isSuccess()
    }.getOrDefault(false)

    /** Called after a read failed to connect: is it because the box is off? Never wakes anything. */
    suspend fun isServerOff(): Boolean = configured && statusCached()?.server == false

    /** The user went somewhere that needs Turnwise: wake the box only if it is not answering. */
    suspend fun wakeIfOff() { if (configured && !turnwiseUp()) wakeAndWait() }

    /** A request succeeded, so the box is clearly on. */
    fun noteUp() { serverOff = false }

    /**
     * Wake the box and wait until Turnwise answers (up to 150 s), showing the banner meanwhile.
     * Used by the Wake button and by explicit sends (uploads); reads never call this.
     * True when the box now answers. One wake at a time; concurrent callers wait on it.
     */
    suspend fun wakeAndWait(): Boolean {
        if (!configured) return false
        lock.withLock {
            val st = runCatching { status() }.getOrNull() ?: return false   // waker unreachable: nothing we can do
            if (st.server && turnwiseUp()) { serverOff = false; return true }
            if (!st.server) runCatching { wake() }.onFailure { return false }
            phase = if (st.server) "Turnwise is starting…" else "Waking the server…"
            try {
                val deadline = nowSec() + WAKE_WAIT_MS / 1000
                var lastWake = nowSec()
                while (nowSec() < deadline) {
                    delay(3_000)
                    if (turnwiseUp()) { serverOff = false; return true }
                    if (nowSec() - lastWake > 30 && runCatching { status().server }.getOrDefault(true).not()) {
                        runCatching { wake() }; lastWake = nowSec()
                    }
                }
                return false
            } finally {
                phase = null
            }
        }
    }
}
