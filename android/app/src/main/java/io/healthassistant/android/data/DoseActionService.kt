package io.healthassistant.android.data

import android.content.Context
import io.healthassistant.android.data.cache.DoseEventDao
import io.healthassistant.android.data.cache.ObservationDatabase
import io.healthassistant.bridge.BridgeClient
import io.healthassistant.shared.doses.DoseAction
import io.healthassistant.shared.doses.DoseActionRequest
import io.healthassistant.shared.doses.DoseLog
import io.healthassistant.shared.doses.DoseRowStore
import io.healthassistant.shared.doses.LocalDoseRow
import io.healthassistant.shared.sync.MutationQueue
import org.koin.core.context.GlobalContext
import java.util.UUID
import kotlin.time.Instant

/**
 * W2.2.2 — the app-side entry point for the three dose actions. It binds the
 * shared [DoseLog] (outbox write + local mirror) to one active connection.
 *
 * The notification action and the medication detail both call [record]; the
 * action is queued in the durable outbox and (for a notification) a background
 * drain sends it. [reconcile] settles the local row's sync state from the
 * outbox after a drain.
 */
class DoseActionService(
    queue: MutationQueue,
    store: DoseRowStore,
    private val connectionId: String,
    private val clock: () -> Long = { System.currentTimeMillis() },
    idGenerator: () -> String = { UUID.randomUUID().toString() },
) {
    private val log = DoseLog(queue, store, idGenerator, clock)

    /** Mirror + queue one dose action. [clientUuid] is the outbox id (the
     *  server's `client_uuid`); a notification action supplies a deterministic
     *  one so a duplicate delivery resolves to a single row. */
    suspend fun record(
        medicationId: String,
        scheduledAtMs: Long,
        action: DoseAction,
        clientUuid: String? = null,
        note: String? = null,
    ): LocalDoseRow {
        val now = Instant.fromEpochMilliseconds(clock())
        val request =
            DoseActionRequest(
                medicationId = medicationId,
                scheduledAt = Instant.fromEpochMilliseconds(scheduledAtMs),
                action = action,
                at = now,
                note = note,
            )
        return log.record(connectionId, request, clientUuid)
    }

    /** Settle this connection's local dose rows against the outbox. */
    suspend fun reconcile() = log.reconcile(connectionId)

    companion object {
        /** Build a service bound to the saved credential, or null when not
         *  configured / Koin is not started (workers fail closed). */
        fun fromContext(context: Context): DoseActionService? {
            val credential = CredentialStore(context.applicationContext).load() ?: return null
            val koin = GlobalContext.getOrNull() ?: return null
            val queue =
                koin
                    .get<MutationQueueProvider>()
                    .forClient(
                        BridgeClient(
                            baseUrl = credential.baseUrl,
                            integrationId = credential.integrationId,
                            apiSecret = credential.apiSecret,
                        ),
                    )
            val store =
                RoomDoseRowStore(
                    koin.get<ObservationDatabase>().doseEventDao(),
                )
            return DoseActionService(queue, store, credential.integrationId)
        }

        /** Build a per-connection service from already-resolved pieces (a Route). */
        fun forConnection(
            queue: MutationQueue,
            dao: DoseEventDao,
            connectionId: String,
        ): DoseActionService = DoseActionService(queue, RoomDoseRowStore(dao), connectionId)
    }
}
