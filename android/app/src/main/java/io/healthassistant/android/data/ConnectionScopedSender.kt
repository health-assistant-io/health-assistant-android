package io.healthassistant.android.data

import io.healthassistant.bridge.BridgeClient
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
        BridgeClient(
            baseUrl = credential.baseUrl,
            integrationId = credential.integrationId,
            apiSecret = credential.apiSecret,
        )
    },
) {
    private val clients = mutableMapOf<String, BridgeClient>()

    fun senderFor(item: OutboxItem): SyncSender {
        val connectionId =
            item.connectionId
                ?: return ReasonSender("connection_unknown")
        if (connectionId == activeConnectionId) return BridgeSyncSender(activeClient)
        val credential =
            loadCredentials().firstOrNull { it.integrationId == connectionId }
                ?: return ReasonSender("connection_gone")
        val client = clients.getOrPut(connectionId) { clientFactory(credential) }
        return BridgeSyncSender(client)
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
