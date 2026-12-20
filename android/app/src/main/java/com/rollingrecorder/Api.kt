package com.rollingrecorder

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

// Models and their JSON parsing are in the shared module (ApiModels.kt). The bridges below keep org.json callers
// (LocalNotes, tests) working unchanged.

private fun JSONObject.kx() = Json.parseToJsonElement(toString()).jsonObject
fun Parse.summary(o: JSONObject) = summary(o.kx())
fun Parse.note(o: JSONObject) = note(o.kx())
fun Parse.chatSummary(o: JSONObject) = chatSummary(o.kx())
fun Parse.chat(o: JSONObject) = chat(o.kx())

/** The Turnwise server, reached over Tailscale. No auth: Tailscale Serve stamps the login. */
object Api {
    lateinit var settings: Settings

    lateinit var context: android.content.Context
    val ready get() = ::context.isInitialized
    val base get() = settings.turnwiseUrl.trim().trimEnd('/')
    fun audioUrl(id: String) = if (LocalNotes.isLocal(id)) LocalNotes.audio(context, id)?.toURI().toString() ?: "" else "$base/api/notes/$id/audio"

    /** The box answered the list with an error while phone notes were still shown; the Notes tab says so. */
    @Volatile var serverListError: String? = null

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    // 20 s cap like the web app: a stalled tunnel becomes a retry banner, never a hang.
    // A connection failure never wakes the box on its own (the recorder is used offline): it only asks the waker
    // whether the box is off, so screens can say so and offer a Wake button.
    private suspend fun call(method: String, path: String, body: JSONObject? = null): String = withContext(Dispatchers.IO) {
        if (!base.startsWith("http")) throw IOException("Set the Turnwise address in Settings")
        try { once(method, path, body).also { Waker.noteUp() } } catch (e: IOException) { if (e !is ApiError && Waker.isServerOff()) throw ServerOff() else throw e }
    }

    private fun once(method: String, path: String, body: JSONObject?): String {
        val c = URL("$base/api$path").openConnection() as HttpURLConnection
        return try {
            c.requestMethod = method
            c.connectTimeout = 20_000
            c.readTimeout = 20_000
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val code = c.responseCode
            if (code !in 200..299) {
                val text = c.errorStream?.bufferedReader()?.readText().orEmpty()
                val detail = runCatching { JSONObject(text).optString("detail") }.getOrNull()?.ifBlank { null }
                throw ApiError(code, detail ?: text.ifBlank { "Turnwise answered $code" })
            }
            c.inputStream.bufferedReader().readText()
        } finally {
            c.disconnect()
        }
    }

    private suspend fun obj(method: String, path: String, body: JSONObject? = null) = JSONObject(call(method, path, body))
    private suspend fun arr(path: String) = JSONArray(call("GET", path))
    private fun <T> JSONArray.list(f: (JSONObject) -> T) = List(length()) { f(getJSONObject(it)) }

    /** Phone notes and box notes in one list, newest first. With phone notes present, a box that is off is a line, not a failure. */
    suspend fun notes(): List<NoteSummary> {
        val local = withContext(Dispatchers.IO) { LocalNotes.list(context).map(Parse::summary) }
        val remote = try { arr("/notes").list(Parse::summary).also { serverListError = null } } catch (t: Throwable) {
            if (local.isEmpty()) throw t
            serverListError = errorText(t); emptyList()
        }
        return (local + remote).sortedByDescending { it.created }
    }
    suspend fun search(q: String): List<NoteSummary> {
        val local = withContext(Dispatchers.IO) { LocalNotes.list(context).map(Parse::summary).filter { n -> runCatching { n.title.contains(q, true) || LocalNotes.transcript(context, n.id)?.toString()?.contains(q, true) == true }.getOrDefault(false) } }
        val remote = try { arr("/search?q=${enc(q)}").list(Parse::summary) } catch (t: Throwable) { if (local.isEmpty()) throw t; emptyList() }
        return (local + remote).sortedByDescending { it.created }
    }
    suspend fun note(id: String) = if (LocalNotes.isLocal(id)) withContext(Dispatchers.IO) { Parse.note(LocalNotes.note(context, id)) } else Parse.note(obj("GET", "/notes/$id"))
    suspend fun patchNote(id: String, body: JSONObject) = if (LocalNotes.isLocal(id)) withContext(Dispatchers.IO) { Parse.note(LocalNotes.patch(context, id, body)) } else Parse.note(obj("PATCH", "/notes/$id", body))
    suspend fun markdown(id: String) = if (LocalNotes.isLocal(id)) withContext(Dispatchers.IO) { LocalNotes.markdown(context, id) } else call("GET", "/notes/$id/md")
    suspend fun retranscribe(id: String) { if (LocalNotes.isLocal(id)) Ingest.redoOnPhone(context, id) else call("POST", "/notes/$id/retranscribe", JSONObject()) }
    suspend fun deleteNote(id: String) { if (LocalNotes.isLocal(id)) withContext(Dispatchers.IO) { LocalNotes.delete(context, id) } else call("DELETE", "/notes/$id") }
    suspend fun folders(): Map<String, Int> = obj("GET", "/folders").let { o -> o.keys().asSequence().associateWith { o.optInt(it) } }

    suspend fun me() = obj("GET", "/me").let { Me(it.optString("login"), it.optString("name"), it.optBoolean("owner")) }
    suspend fun settings() = obj("GET", "/settings")
    suspend fun putSettings(body: JSONObject) = obj("PUT", "/settings", body)
    suspend fun speakers(): Map<String, Int> = obj("GET", "/speakers").let { o -> o.keys().asSequence().associateWith { o.optInt(it) } }
    suspend fun forgetSpeaker(name: String) { call("DELETE", "/speakers/${enc(name).replace("+", "%20")}") }

    suspend fun chats(note: String? = null): List<ChatSummary> {
        if (note != null && LocalNotes.isLocal(note)) return withContext(Dispatchers.IO) { LocalNotes.chats(context, note).map(Parse::chatSummary) }
        val local = if (note == null) withContext(Dispatchers.IO) { LocalNotes.chats(context, null).map(Parse::chatSummary) } else emptyList()
        val remote = try { arr("/chats" + (note?.let { "?note=${enc(it)}" } ?: "")).list(Parse::chatSummary) } catch (t: Throwable) { if (local.isEmpty()) throw t; emptyList() }
        return (local + remote).sortedByDescending { it.updated }
    }
    suspend fun newChat(note: String?, model: String? = null) =
        if (note != null && LocalNotes.isLocal(note)) withContext(Dispatchers.IO) { Parse.chat(LocalNotes.newChat(context, note)) }
        else Parse.chat(obj("POST", "/chats", JSONObject().apply { if (note != null) put("note", note); if (model != null) put("model", model) }))
    suspend fun chat(sid: String) = if (LocalNotes.isLocalChat(sid)) withContext(Dispatchers.IO) { Parse.chat(LocalNotes.chat(context, sid) ?: throw ApiError(404, "chat gone")) } else Parse.chat(obj("GET", "/chats/$sid"))
    suspend fun ask(sid: String, text: String, model: String): Chat {
        if (!LocalNotes.isLocalChat(sid)) return Parse.chat(obj("POST", "/chats/$sid/ask", JSONObject().put("text", text).put("model", model)))
        return withContext(Dispatchers.IO) {
            val c = LocalNotes.chat(context, sid) ?: throw ApiError(404, "chat gone")
            val msgs = c.getJSONArray("messages"); val now = System.currentTimeMillis() / 1000.0
            msgs.put(JSONObject().put("role", "user").put("text", text).put("ts", now).put("model", "phone"))
            try {
                val (answer, sources) = PhonePipeline.ask(context, c.optString("note"), text)
                msgs.put(JSONObject().put("role", "assistant").put("text", answer).put("sources", sources).put("ts", System.currentTimeMillis() / 1000.0).put("model", "phone"))
            } catch (t: Throwable) {
                msgs.put(JSONObject().put("role", "assistant").put("text", "").put("error", errorText(t)).put("ts", now).put("model", "phone"))
            }
            if (TranscribeService.current == null) LlamaServer.release()
            LocalNotes.saveChat(context, c); Parse.chat(c)
        }
    }
    suspend fun clearChat(sid: String) { if (LocalNotes.isLocalChat(sid)) withContext(Dispatchers.IO) { LocalNotes.chat(context, sid)?.let { LocalNotes.saveChat(context, it.put("messages", JSONArray())) } } else call("POST", "/chats/$sid/clear", JSONObject()) }
    suspend fun deleteChat(sid: String) { if (LocalNotes.isLocalChat(sid)) withContext(Dispatchers.IO) { LocalNotes.deleteChat(context, sid) } else call("DELETE", "/chats/$sid") }
}

/** The shared screens' view of [Api]: notes and chats on the box and, for phone- ids, on this phone. */
object AndroidBackend : Backend {
    private fun JsonObject.org() = JSONObject(toString())
    private fun JSONObject.kxo() = Json.parseToJsonElement(toString()).jsonObject
    override fun audioUrl(id: String) = Api.audioUrl(id)
    override suspend fun notes() = Api.notes()
    override suspend fun search(q: String) = Api.search(q)
    override suspend fun note(id: String) = Api.note(id)
    override suspend fun patchNote(id: String, body: JsonObject) = Api.patchNote(id, body.org())
    override suspend fun markdown(id: String) = Api.markdown(id)
    override suspend fun retranscribe(id: String) = Api.retranscribe(id)
    override suspend fun deleteNote(id: String) = Api.deleteNote(id)
    override suspend fun folders() = Api.folders()
    override suspend fun me() = Api.me()
    override suspend fun settings() = Api.settings().kxo()
    override suspend fun putSettings(body: JsonObject) = Api.putSettings(body.org()).kxo()
    override suspend fun speakers() = Api.speakers()
    override suspend fun forgetSpeaker(name: String) = Api.forgetSpeaker(name)
    override suspend fun chats(note: String?) = Api.chats(note)
    override suspend fun newChat(note: String?, model: String?) = Api.newChat(note, model)
    override suspend fun chat(sid: String) = Api.chat(sid)
    override suspend fun ask(sid: String, text: String, model: String) = Api.ask(sid, text, model)
    override suspend fun clearChat(sid: String) = Api.clearChat(sid)
    override suspend fun deleteChat(sid: String) = Api.deleteChat(sid)
}
