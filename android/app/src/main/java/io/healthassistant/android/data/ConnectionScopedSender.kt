package io.healthassistant.android.data

import io.healthassistant.bridge.BridgeClient
import io.healthassistant.shared.sync.BridgeSyncSender
import io.healthassistant.shared.sync.OutboxItem
import io.healthassistant.shared.sync.SendResult
import io.healthassistant.shared.sync.SyncSender

/**
 * Resolves the bridge client for an outbox row from its `connectionId`, so a
 * document queued for patient B is sent with B's credential even when A is
 * active by the time the drain runs. A row whose connection was removed
 * dead-letters instead of being re-sent through another patient.
 */
class ConnectionScopedSender(
    private val credentials: CredentialStore,
    private val activeClient: BridgeClient,
    private val activeConnectionId: String?,
) {
    private val clients = mutableMapOf<String, BridgeClient>()

    fun senderFor(item: OutboxItem): SyncSender {
        val connectionId = item.connectionId ?: return BridgeSyncSender(activeClient)
        if (connectionId == activeConnectionId) return BridgeSyncSender(activeClient)
        val credential =
            credentials.loadAll().firstOrNull { it.integrationId == connectionId }
                ?: return MissingConnectionSender
        val client =
            clients.getOrPut(connectionId) {
                BridgeClient(
                    baseUrl = credential.baseUrl,
                    integrationId = credential.integrationId,
                    apiSecret = credential.apiSecret,
                )
            }
        return BridgeSyncSender(client)
    }

    private object MissingConnectionSender : SyncSender {
        override suspend fun send(
            method: String,
            path: String,
            body: ByteArray,
        ): SendResult = SendResult.Permanent(statusCode = null, message = "connection_gone")
    }
}
