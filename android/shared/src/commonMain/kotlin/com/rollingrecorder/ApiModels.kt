package com.rollingrecorder

import kotlinx.datetime.LocalDateTime
import kotlinx.io.IOException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

// ---------- models (shapes as served by audio-notes/server.py) ----------

data class NoteStatus(val state: String, val detail: String, val started: Double?) {
    val busy get() = state !in setOf("done", "error", "recording")
}

data class NoteSummary(
    val id: String, val title: String, val created: String, val folder: String, val duration: Double?,
    val status: NoteStatus, val speakers: List<String>, val summary: String, val snippet: String?,
)

data class Segment(val start: Double, val end: Double, val speaker: String, val text: String, val hinglish: String?, val english: String?)
data class ActionItem(val owner: String?, val item: String)

data class Note(
    val id: String, val title: String, val created: String, val folder: String, val duration: Double?,
    val status: NoteStatus, val warning: String?, val backend: String?, val summary: String,
    /** Diarization key → given name (null until someone names the voice). */
    val speakers: Map<String, String?>,
    val segments: List<Segment>, val actionItems: List<ActionItem>,
) {
    fun speakerName(key: String) = speakers[key] ?: spkLabel(key)
}

data class ChatSummary(val id: String, val title: String, val note: String?, val model: String, val updated: Double, val count: Int)
data class Source(
    val note: String, val title: String, val created: String, val turn: Int, val start: Double,
    val speaker: String, val hinglish: String, val english: String,
)
data class Message(
    val role: String, val text: String, val pending: Boolean, val detail: String, val error: String?,
    val model: String, val ts: Double, val sources: List<Source>,
)
data class Chat(val id: String, val title: String, val note: String?, val model: String, val messages: List<Message>) {
    val answering get() = messages.lastOrNull()?.pending == true
}
data class Me(val login: String, val name: String, val owner: Boolean)

fun spkLabel(k: String) = if (k.startsWith("SPEAKER_")) "Speaker ${(k.substringAfterLast('_').toIntOrNull() ?: 0) + 1}" else k

/** Note "created" is naive local ISO time (the server's clock), not UTC. Fractional seconds are allowed. */
fun parseCreated(iso: String): LocalDateTime? = runCatching { LocalDateTime.parse(iso) }.getOrNull()

/** Pure JSON → model functions, kept apart from the network so they can be unit-tested. Lenient like org.json's opt*. */
object Parse {
    private fun JsonObject.prim(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }
    private fun JsonObject.str(k: String) = prim(k)?.content ?: ""
    private fun JsonObject.strOrNull(k: String) = prim(k)?.content
    private fun JsonObject.dbl(k: String) = prim(k)?.doubleOrNull
    private fun JsonObject.num(k: String) = dbl(k) ?: Double.NaN
    private fun JsonObject.int(k: String) = prim(k)?.let { it.intOrNull ?: it.doubleOrNull?.toInt() } ?: 0
    private fun JsonObject.bool(k: String) = prim(k)?.booleanOrNull ?: false
    private fun JsonObject.obj(k: String) = this[k] as? JsonObject
    private fun <T> JsonObject.list(k: String, f: (JsonObject) -> T) = (this[k] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(f) }
    private fun JsonObject.strings(k: String) = (this[k] as? JsonArray).orEmpty().map { (it as? JsonPrimitive)?.takeIf { p -> p !is JsonNull }?.content ?: "" }

    fun status(o: JsonObject?) = NoteStatus(o?.str("state")?.ifEmpty { "queued" } ?: "queued", o?.str("detail") ?: "", o?.dbl("started"))

    fun summary(o: JsonObject) = NoteSummary(
        o.str("id"), o.str("title"), o.str("created"), o.str("folder"), o.dbl("duration"),
        status(o.obj("status")), o.strings("speakers"), o.str("summary"), o.strOrNull("snippet"),
    )

    fun note(o: JsonObject): Note {
        // /api/notes/{id} merges the transcript over the summary: speakers is a dict once transcribed, a list before.
        val spk = o.obj("speakers")
        val speakers = spk?.keys?.associateWith { k -> spk.strOrNull(k)?.ifBlank { null } } ?: emptyMap()
        return Note(
            o.str("id"), o.str("title"), o.str("created"), o.str("folder"), o.dbl("duration"),
            status(o.obj("status")), o.strOrNull("warning"), o.strOrNull("backend"), o.str("summary"), speakers,
            o.list("segments") { s ->
                Segment(s.num("start"), s.num("end"), s.str("speaker"), s.str("text"), s.strOrNull("hinglish"), s.strOrNull("english"))
            },
            o.list("action_items") { ActionItem(it.strOrNull("owner")?.ifBlank { null }, it.str("item")) },
        )
    }

    fun chatSummary(o: JsonObject) = ChatSummary(o.str("id"), o.str("title"), o.strOrNull("note"), o.str("model").ifEmpty { "local" }, o.num("updated"), o.int("count"))

    fun chat(o: JsonObject) = Chat(
        o.str("id"), o.str("title"), o.strOrNull("note"), o.str("model").ifEmpty { "local" },
        o.list("messages") { m ->
            Message(
                m.str("role"), m.str("text"), m.bool("pending"), m.str("detail"), m.strOrNull("error"),
                m.str("model").ifEmpty { "local" }, m.num("ts"),
                m.list("sources") { s ->
                    Source(s.str("note"), s.str("title"), s.str("created"), s.int("turn"), s.num("start"), s.str("speaker"), s.str("hinglish"), s.str("english"))
                },
            )
        },
    )

    fun me(o: JsonObject) = Me(o.str("login"), o.str("name"), o.bool("owner"))
    fun counts(o: JsonObject): Map<String, Int> = o.keys.associateWith { o.int(it) }
}

class ApiError(val code: Int, message: String) : IOException(message)

/** The waker says the box is powered off; screens offer a Wake button. */
class ServerOff : IOException("Turnwise server is off")

/** Notes made and kept on the phone itself (Android's on-device mode). */
fun isPhoneNote(id: String) = id.startsWith("phone-")

