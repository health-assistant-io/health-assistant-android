package io.healthassistant.shared.chat

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonObject

/**
 * The chat surface behind the bridge. The JVM implementation ([BridgeChatGateway]
 * in `jvmMain`) wraps the bridge SDK; tests provide a scripted fake that
 * replays recorded SSE frames.
 */
interface ChatGateway {
    suspend fun listSessions(): List<ChatSessionWire>

    /** One session's messages in chronological order (the bridge returns newest
     *  first and the implementation reverses it). */
    suspend fun listMessages(sessionId: String): List<ChatMessageWire>

    suspend fun renameSession(sessionId: String, title: String): ChatSessionWire

    /**
     * Record a HITL resolution. Callers must pass only read-only (`ask_user`)
     * cards: write cards are previews in the app and would answer 403 over the
     * bridge credential (BRG-012 / ADR-0015).
     */
    suspend fun resolveTask(
        sessionId: String,
        proposalId: String,
        status: String,
        finalPayload: JsonObject? = null,
    )

    /** Voice input → text. Audio is ephemeral server-side. */
    suspend fun transcribe(audio: ByteArray, mime: String): String

    /** `POST /ai/chat/stream`, yielding raw SSE lines. */
    fun streamChat(message: String, sessionId: String?): Flow<String>

    /** `POST /ai/sessions/{id}/resume`, the HITL continuation stream. */
    fun resume(sessionId: String, messageId: String? = null): Flow<String>
}
