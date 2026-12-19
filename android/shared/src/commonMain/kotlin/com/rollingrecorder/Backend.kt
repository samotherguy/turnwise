package com.rollingrecorder

import kotlinx.serialization.json.JsonObject

/**
 * The Turnwise server's API as the shared screens use it. The iOS app's [Server] is one; Android's adapter over its
 * Api also routes notes and chats made on the phone itself.
 */
interface Backend {
    fun audioUrl(id: String): String
    suspend fun notes(): List<NoteSummary>
    suspend fun search(q: String): List<NoteSummary>
    suspend fun note(id: String): Note
    suspend fun patchNote(id: String, body: JsonObject): Note
    suspend fun markdown(id: String): String
    suspend fun retranscribe(id: String)
    suspend fun deleteNote(id: String)
    suspend fun folders(): Map<String, Int>

    suspend fun me(): Me
    suspend fun settings(): JsonObject
    suspend fun putSettings(body: JsonObject): JsonObject
    suspend fun speakers(): Map<String, Int>
    suspend fun forgetSpeaker(name: String)

    suspend fun chats(note: String? = null): List<ChatSummary>
    suspend fun newChat(note: String?, model: String? = null): Chat
    suspend fun chat(sid: String): Chat
    suspend fun ask(sid: String, text: String, model: String): Chat
    suspend fun clearChat(sid: String)
    suspend fun deleteChat(sid: String)
}
