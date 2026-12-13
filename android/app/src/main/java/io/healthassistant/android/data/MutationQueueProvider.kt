package io.healthassistant.android.data

import android.content.Context
import io.healthassistant.bridge.BridgeClient
import io.healthassistant.shared.bridge.BridgeClients
import io.healthassistant.shared.sync.BridgeSyncSender
import io.healthassistant.shared.sync.MutationQueue
import io.healthassistant.shared.sync.OutboxStore
import io.healthassistant.shared.sync.SyncSender
import java.util.UUID

/**
 * Android adapter for the platform-neutral [MutationQueue] (BUG-012): supplies
 * the process-wide [OutboxStore] plus the UUID/clock seams the app owns. A
 * queue is connection-scoped, so callers bind it to the patient the form was
 * opened for ([forConnection]) rather than to whichever connection is active at
 * submit time.
 */
class MutationQueueProvider(
    private val store: OutboxStore,
    private val credentials: CredentialStore,
) : FormQueueFactory {
    fun forClient(client: BridgeClient): MutationQueue = forConnection(client.integrationId, client)

    /**
     * A queue whose rows and immediate sends always target [connectionId]. The
     * [activeClient] is reused when it already belongs to that patient; another
     * saved connection is resolved from the credential store, and a removed one
     * gets a refusing sender so the drain dead-letters `connection_gone` instead
     * of borrowing the active patient.
     */
    override fun forConnection(
        connectionId: String,
        activeClient: BridgeClient?,
    ): MutationQueue {
        val sender: SyncSender =
            clientFor(connectionId, activeClient)?.let(::BridgeSyncSender)
                ?: ReasonSender("connection_gone")
        return MutationQueue(
            store = store,
            sender = sender,
            idGenerator = { UUID.randomUUID().toString() },
            clock = { System.currentTimeMillis() },
            connectionId = connectionId,
        )
    }

    /** The client for [connectionId], reusing [activeClient] when it matches. */
    override fun clientFor(
        connectionId: String,
        activeClient: BridgeClient?,
    ): BridgeClient? {
        if (activeClient?.integrationId == connectionId) return activeClient
        val credential = credentials.loadAll().firstOrNull { it.integrationId == connectionId } ?: return null
        return runCatching {
            BridgeClients.create(
                baseUrl = credential.baseUrl,
                integrationId = credential.integrationId,
                apiSecret = credential.apiSecret,
                allowCleartext = credential.allowCleartext,
            )
        }.getOrNull()
    }

    fun documentUploads(context: Context): DocumentUploadQueue =
        DocumentUploadQueue(
            store,
            EncryptedStagedFileStore(context),
            CredentialConnectionRouter(credentials),
        )
}
