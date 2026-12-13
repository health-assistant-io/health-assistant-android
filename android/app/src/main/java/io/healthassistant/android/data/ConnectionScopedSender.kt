package io.healthassistant.android.data

import io.healthassistant.bridge.BridgeClient
import io.healthassistant.shared.bridge.BridgeClients
import io.healthassistant.shared.onboarding.CleartextNotAllowedException
import io.healthassistant.shared.onboarding.ConnectionCredential
import io.healthassistant.shared.sync.BridgeSyncSender
import io.healthassistant.shared.sync.OutboxItem
import io.healthassistant.shared.sync.SendResult
import io.healthassistant.shared.sync.SyncSender

/**
 * Resolves the bridge client for an outbox row from its `connectionId`, so a
 * document queued for patient B is sent with B's credential even when A is
 * active by the time the drain runs.
 *
 * A row with no `connectionId` is **never** sent through the active client: it
 * predates the column, so the patient is unknown and the row is dead-lettered
 * (`connection_unknown`). A removed connection dead-letters `connection_gone`.
 */
class ConnectionScopedSender(
    private val loadCredentials: () -> List<ConnectionCredential>,
    private val activeClient: BridgeClient,
    private val activeConnectionId: String?,
    private val clientFactory: (ConnectionCredential) -> BridgeClient = { credential ->
        BridgeClients.create(
            baseUrl = credential.baseUrl,
            integrationId = credential.integrationId,
            apiSecret = credential.apiSecret,
            allowCleartext = credential.allowCleartext,
        )
    },
    private val onAttention: suspend (String) -> Unit = {},
    private val onRevoked: suspend (String) -> Unit = {},
) {
    private val clients = mutableMapOf<String, BridgeClient>()

    fun senderFor(item: OutboxItem): SyncSender {
        val connectionId =
            item.connectionId
                ?: return ReasonSender("connection_unknown")
        val client =
            if (connectionId == activeConnectionId) {
                activeClient
            } else {
                val credential =
                    loadCredentials().firstOrNull { it.integrationId == connectionId }
                        ?: return ReasonSender("connection_gone")
                try {
                    clients.getOrPut(connectionId) { clientFactory(credential) }
                } catch (_: CleartextNotAllowedException) {
                    return ReasonSender("connection_blocked")
                }
            }
        return RevocationReportingSender(connectionId, BridgeSyncSender(client), onAttention, onRevoked)
    }
}

/**
 * A 401 is an actionable credential-attention state, not data loss: it is
 * reported and converted to a retryable result so queued writes are never
 * dead-lettered. Only the typed revocation probe can purge.
 */
internal class RevocationReportingSender(
    private val connectionId: String,
    private val delegate: SyncSender,
    private val onAttention: suspend (String) -> Unit,
    private val onRevoked: suspend (String) -> Unit = {},
) : SyncSender {
    override suspend fun send(
        method: String,
        path: String,
        body: ByteArray,
    ): SendResult {
        val result = delegate.send(method, path, body)
        if (result is SendResult.Permanent) {
            if (result.code == "integration_revoked") {
                onRevoked(connectionId)
            } else if (result.statusCode == 401) {
                onAttention(connectionId)
                return SendResult.Transient(result.statusCode, result.message, result.code)
            }
        }
        return result
    }
}

/** Permanent refusal with an explicit dead-letter reason. */
internal class ReasonSender(
    private val reason: String,
) : SyncSender {
    override suspend fun send(
        method: String,
        path: String,
        body: ByteArray,
    ): SendResult = SendResult.Permanent(statusCode = null, message = reason)
}
