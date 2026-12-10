package io.healthassistant.shared.chat

import io.healthassistant.bridge.BridgeClient
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.Base64

/**
 * [ChatGateway] over the bridge SDK. Raw SSE lines (not generated bridge
 * models) are returned so the common parser owns the frame vocabulary and the
 * app can be tested with a recorded stream.
 */
class BridgeChatGateway(
    private val client: BridgeClient,
) : ChatGateway {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    /** Oversized protocol lines dropped before parsing (a hostile stream). */
    @Volatile
    var droppedStreamLines: Long = 0
        private set

    override suspend fun listSessions(): List<ChatSessionWire> =
        json
            .decodeFromString(
                ChatSessionEnvelope.serializer(),
                client.requestText("GET", "/ai/sessions"),
            ).data

    override suspend fun listMessages(sessionId: String): List<ChatMessageWire> =
        json
            .decodeFromString(
                ChatMessageEnvelope.serializer(),
                client.requestText("GET", "/ai/sessions/${checkedId(sessionId)}/messages"),
            ).data
            .reversed()

    override suspend fun renameSession(sessionId: String, title: String): ChatSessionWire {
        val body = buildJsonObject { put("title", title) }
        val text =
            client.requestText(
                "PATCH",
                "/ai/sessions/${checkedId(sessionId)}",
                json.encodeToString(JsonObject.serializer(), body).encodeToByteArray(),
            )
        val result = json.decodeFromString(ChatRenameResult.serializer(), text)
        return ChatSessionWire(id = result.id, title = result.title, updatedAt = result.updatedAt)
    }

    override suspend fun resolveTask(
        sessionId: String,
        proposalId: String,
        status: String,
        finalPayload: JsonObject?,
    ) {
        require(status == "confirmed" || status == "dismissed") { "invalid resolution status" }
        val body =
            buildJsonObject {
                put("status", status)
                finalPayload?.let { put("final_payload", it) }
            }
        client.requestText(
            "POST",
            "/ai/sessions/${checkedId(sessionId)}/tasks/${checkedId(proposalId)}/resolve",
            json.encodeToString(JsonObject.serializer(), body).encodeToByteArray(),
        )
    }

    override suspend fun transcribe(audio: ByteArray, mime: String): String {
        val body =
            buildJsonObject {
                put("data", Base64.getEncoder().encodeToString(audio))
                put("mime", mime)
            }
        val text =
            client.requestText(
                "POST",
                "/ai/transcribe",
                json.encodeToString(JsonObject.serializer(), body).encodeToByteArray(),
            )
        val result = json.decodeFromString(TranscriptionWire.serializer(), text)
        return result.text.orEmpty()
    }

    override fun streamChat(message: String, sessionId: String?): Flow<String> {
        val body =
            buildJsonObject {
                put("message", message)
                sessionId?.let { put("session_id", checkedId(it)) }
            }
        return client.requestLines(
            "POST",
            "/ai/chat/stream",
            json.encodeToString(JsonObject.serializer(), body).encodeToByteArray(),
        ).bounded()
    }

    override fun resume(sessionId: String, messageId: String?): Flow<String> {
        val body = buildJsonObject { messageId?.let { put("message_id", checkedId(it)) } }
        return client.requestLines(
            "POST",
            "/ai/sessions/${checkedId(sessionId)}/resume",
            json.encodeToString(JsonObject.serializer(), body).encodeToByteArray(),
        ).bounded()
    }

    private fun Flow<String>.bounded(): Flow<String> =
        mapNotNull { line ->
            if (line.length > MAX_SSE_LINE_CHARS) {
                droppedStreamLines++
                null
            } else {
                line
            }
        }

    private fun checkedId(value: String): String {
        require(CANONICAL_UUID.matches(value)) { "invalid chat id" }
        return value
    }

    companion object {
        private val CANONICAL_UUID =
            Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
    }
}

@kotlinx.serialization.Serializable
private data class TranscriptionWire(
    val text: String? = null,
    val success: Boolean = false,
)
