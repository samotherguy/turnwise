package com.rollingrecorder

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.onUpload
import io.ktor.client.plugins.timeout
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.http.encodeURLParameter
import io.ktor.http.encodeURLPathPart
import io.ktor.http.isSuccess
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/**
 * The Turnwise server's REST API (audio-notes/server.py), reached over Tailscale. No auth: Tailscale Serve stamps the login.
 * The iOS app talks to it through this; the Android app still uses its own Api, which also routes phone-made notes.
 */
class Server(baseUrl: String) : Backend {
    val base = baseUrl.trim().trimEnd('/')

    // 20 s cap like the web app: a stalled tunnel becomes a retry banner, never a hang.
    private val http = HttpClient {
        expectSuccess = false
        install(HttpTimeout) { connectTimeoutMillis = 20_000; requestTimeoutMillis = 20_000 }
    }

    override fun audioUrl(id: String) = "$base/api/notes/$id/audio"

    private suspend fun call(method: HttpMethod, path: String, body: JsonElement? = null): String {
        if (!base.startsWith("http")) throw IOException("Set the Turnwise address in Settings")
        // A connection failure never wakes the box on its own: it only asks the waker whether the box is off,
        // so screens can say so and offer a Wake button.
        val r = try {
            http.request("$base/api$path") {
                this.method = method
                if (body != null) { contentType(ContentType.Application.Json); setBody(body.toString()) }
            }.also { Waker.noteUp() }
        } catch (t: Throwable) {
            if (t !is kotlinx.coroutines.CancellationException && isUnreachable(t) && Waker.isServerOff()) throw ServerOff() else throw t
        }
        val text = r.bodyAsText()
        if (!r.status.isSuccess()) {
            val detail = runCatching { (Json.parseToJsonElement(text).jsonObject["detail"] as? JsonPrimitive)?.content }.getOrNull()?.ifBlank { null }
            throw ApiError(r.status.value, detail ?: text.ifBlank { "Turnwise answered ${r.status.value}" })
        }
        return text
    }

    private suspend fun obj(method: HttpMethod, path: String, body: JsonElement? = null) = Json.parseToJsonElement(call(method, path, body)).jsonObject
    private suspend fun arr(path: String): List<JsonObject> = Json.parseToJsonElement(call(HttpMethod.Get, path)).jsonArray.mapNotNull { it as? JsonObject }

    override suspend fun notes(): List<NoteSummary> = arr("/notes").map(Parse::summary).sortedByDescending { it.created }
    override suspend fun search(q: String): List<NoteSummary> = arr("/search?q=${q.encodeURLParameter()}").map(Parse::summary)
    override suspend fun note(id: String): Note = Parse.note(obj(HttpMethod.Get, "/notes/$id"))
    override suspend fun patchNote(id: String, body: JsonObject): Note = Parse.note(obj(HttpMethod.Patch, "/notes/$id", body))
    override suspend fun markdown(id: String): String = call(HttpMethod.Get, "/notes/$id/md")
    override suspend fun retranscribe(id: String) { call(HttpMethod.Post, "/notes/$id/retranscribe", JsonObject(emptyMap())) }
    override suspend fun deleteNote(id: String) { call(HttpMethod.Delete, "/notes/$id") }
    override suspend fun folders(): Map<String, Int> = Parse.counts(obj(HttpMethod.Get, "/folders"))
    override suspend fun me(): Me = Parse.me(obj(HttpMethod.Get, "/me"))
    override suspend fun settings(): JsonObject = obj(HttpMethod.Get, "/settings")
    override suspend fun putSettings(body: JsonObject): JsonObject = obj(HttpMethod.Put, "/settings", body)
    override suspend fun speakers(): Map<String, Int> = Parse.counts(obj(HttpMethod.Get, "/speakers"))
    override suspend fun forgetSpeaker(name: String) { call(HttpMethod.Delete, "/speakers/${name.encodeURLPathPart()}") }

    override suspend fun chats(note: String?): List<ChatSummary> =
        arr("/chats" + (note?.let { "?note=${it.encodeURLParameter()}" } ?: "")).map(Parse::chatSummary).sortedByDescending { it.updated }
    override suspend fun newChat(note: String?, model: String?): Chat = Parse.chat(obj(HttpMethod.Post, "/chats", buildJsonObject {
        if (note != null) put("note", note)
        if (model != null) put("model", model)
    }))
    override suspend fun chat(sid: String): Chat = Parse.chat(obj(HttpMethod.Get, "/chats/$sid"))
    override suspend fun ask(sid: String, text: String, model: String): Chat =
        Parse.chat(obj(HttpMethod.Post, "/chats/$sid/ask", buildJsonObject { put("text", text); put("model", model) }))
    override suspend fun clearChat(sid: String) { call(HttpMethod.Post, "/chats/$sid/clear", JsonObject(emptyMap())) }
    override suspend fun deleteChat(sid: String) { call(HttpMethod.Delete, "/chats/$sid") }

    /**
     * Sends a recording to Turnwise (POST /api/upload, raw body). A re-send of the same audio returns the existing note.
     * Sending is explicit, so like Android this wakes the box if it is off and sends again. [onProgress] gets 0..1.
     */
    suspend fun upload(
        bytes: ByteArray, filename: String, createdSec: Long, title: String, folder: String, onProgress: (Float) -> Unit = {},
    ): Uploaded = try {
        uploadOnce(bytes, filename, createdSec, title, folder, onProgress)
    } catch (t: Throwable) {
        if (t is kotlinx.coroutines.CancellationException || t is ApiError || !Waker.wakeAndWait()) throw t
        uploadOnce(bytes, filename, createdSec, title, folder, onProgress)
    }

    private suspend fun uploadOnce(
        bytes: ByteArray, filename: String, createdSec: Long, title: String, folder: String, onProgress: (Float) -> Unit,
    ): Uploaded {
        if (!base.startsWith("http")) throw IOException("Set the Turnwise address in Settings")
        fun q(s: String) = s.encodeURLParameter()
        val r = http.request("$base/api/upload?filename=${q(filename)}&created=$createdSec&title=${q(title)}&folder=${q(folder)}") {
            method = HttpMethod.Post
            contentType(ContentType.Application.OctetStream)
            setBody(bytes)
            // An hour of audio over a slow link: give it time, but keep the short connect timeout.
            timeout { requestTimeoutMillis = 30 * 60_000L; socketTimeoutMillis = 120_000L }
            onUpload { sent, total -> if (total != null && total > 0) onProgress(sent.toFloat() / total) }
        }
        val text = r.bodyAsText()
        if (!r.status.isSuccess()) {
            val detail = runCatching { (Json.parseToJsonElement(text).jsonObject["detail"] as? JsonPrimitive)?.content }.getOrNull()?.ifBlank { null }
            throw ApiError(r.status.value, detail ?: "Upload failed (${r.status.value})")
        }
        Waker.noteUp()
        val o = Json.parseToJsonElement(text).jsonObject
        return Uploaded(o.text("id") ?: throw IOException("Turnwise sent no note id"), o.text("duplicate") == "true")
    }
}

data class Uploaded(val id: String, val duplicate: Boolean)

/** A string field of a loosely typed server object, or null. */
fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.content

