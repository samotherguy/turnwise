package com.rollingrecorder

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.http.encodeURLParameter
import io.ktor.http.isSuccess
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/**
 * The Turnwise server's REST API (audio-notes/server.py), reached over Tailscale. No auth: Tailscale Serve stamps the login.
 * The iOS app talks to it through this; the Android app still uses its own Api, which also routes phone-made notes.
 */
class Server(baseUrl: String) : NotesBackend {
    val base = baseUrl.trim().trimEnd('/')

    // 20 s cap like the web app: a stalled tunnel becomes a retry banner, never a hang.
    private val http = HttpClient {
        expectSuccess = false
        install(HttpTimeout) { connectTimeoutMillis = 20_000; requestTimeoutMillis = 20_000 }
    }

    override fun audioUrl(id: String) = "$base/api/notes/$id/audio"

    private suspend fun call(method: HttpMethod, path: String, body: JsonElement? = null): String {
        if (!base.startsWith("http")) throw IOException("Set the Turnwise address in Settings")
        val r = http.request("$base/api$path") {
            this.method = method
            if (body != null) { contentType(ContentType.Application.Json); setBody(body.toString()) }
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

    suspend fun notes(): List<NoteSummary> = arr("/notes").map(Parse::summary).sortedByDescending { it.created }
    suspend fun search(q: String): List<NoteSummary> = arr("/search?q=${q.encodeURLParameter()}").map(Parse::summary)
    override suspend fun note(id: String): Note = Parse.note(obj(HttpMethod.Get, "/notes/$id"))
    override suspend fun patchNote(id: String, body: JsonObject): Note = Parse.note(obj(HttpMethod.Patch, "/notes/$id", body))
    override suspend fun markdown(id: String): String = call(HttpMethod.Get, "/notes/$id/md")
    override suspend fun retranscribe(id: String) { call(HttpMethod.Post, "/notes/$id/retranscribe", JsonObject(emptyMap())) }
    override suspend fun deleteNote(id: String) { call(HttpMethod.Delete, "/notes/$id") }
    override suspend fun folders(): Map<String, Int> = Parse.counts(obj(HttpMethod.Get, "/folders"))
    suspend fun me(): Me = Parse.me(obj(HttpMethod.Get, "/me"))
    suspend fun settings(): JsonObject = obj(HttpMethod.Get, "/settings")
}

/** A string field of a loosely typed server object, or null. */
fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.content

