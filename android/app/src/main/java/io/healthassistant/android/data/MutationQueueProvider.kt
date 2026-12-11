package io.healthassistant.android.data

import android.content.Context
import io.healthassistant.bridge.BridgeClient
import io.healthassistant.shared.sync.BridgeSyncSender
import io.healthassistant.shared.sync.MutationQueue
import io.healthassistant.shared.sync.OutboxStore
import java.util.UUID

/**
 * Android adapter for the platform-neutral [MutationQueue] (BUG-012): supplies
 * the process-wide [OutboxStore] plus the UUID/clock seams the app owns. The
 * queue is connection-scoped, so callers build one per active [BridgeClient].
 */
class MutationQueueProvider(
    private val store: OutboxStore,
    private val credentials: CredentialStore,
) {
    fun forClient(client: BridgeClient): MutationQueue =
        MutationQueue(
            store = store,
            sender = BridgeSyncSender(client),
            idGenerator = { UUID.randomUUID().toString() },
            clock = { System.currentTimeMillis() },
            connectionId = client.integrationId,
        )

    fun documentUploads(context: Context): DocumentUploadQueue =
        DocumentUploadQueue(
            store,
            EncryptedStagedFileStore(context),
            CredentialConnectionRouter(credentials),
        )
}
