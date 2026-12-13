package io.healthassistant.android.data

import android.content.Context
import io.healthassistant.android.data.cache.DoseEventDao
import io.healthassistant.android.data.cache.MedicationSupplyDao
import io.healthassistant.android.data.cache.ObservationDatabase
import io.healthassistant.android.work.DoseReminderPolicy
import io.healthassistant.android.work.MedicationReminderResync
import io.healthassistant.android.work.MedicationReminderScheduler
import io.healthassistant.android.work.SyncNotifications
import io.healthassistant.shared.bridge.BridgeClients
import io.healthassistant.shared.doses.DoseAction
import io.healthassistant.shared.doses.DoseActionRequest
import io.healthassistant.shared.doses.DoseLog
import io.healthassistant.shared.doses.DoseRowStore
import io.healthassistant.shared.doses.DoseSyncState
import io.healthassistant.shared.doses.LocalDoseRow
import io.healthassistant.shared.doses.SnoozeWindow
import io.healthassistant.shared.doses.doseClientUuid
import io.healthassistant.shared.sync.MutationQueue
import kotlinx.datetime.TimeZone
import org.koin.core.context.GlobalContext
import java.util.UUID
import kotlin.time.Instant

/** What the reminder policy needs to decide arm/cancel for one dose action. */
data class DoseReminderRequest(
    val medicationId: String,
    val scheduledAtMs: Long,
    val action: DoseAction,
    val snoozedUntilMs: Long?,
)

/**
 * W2.2.2 — the app-side entry point for the three dose actions, and the **single
 * choke point** for the reminder policy. Notification and detail sheet both call
 * [record], so a snooze re-arms at `snoozed_until` and a Taken/Skipped cancels a
 * pending snooze from either surface.
 *
 * The outbox write + local mirror live in the shared [DoseLog]; [reconcile]
 * settles the local row's sync state from the outbox after a drain.
 */
class DoseActionService(
    queue: MutationQueue,
    store: DoseRowStore,
    private val connectionId: String,
    private val zone: TimeZone = TimeZone.currentSystemDefault(),
    private val clock: () -> Long = { System.currentTimeMillis() },
    idGenerator: () -> String = { UUID.randomUUID().toString() },
    private val reminderPolicy: suspend (DoseReminderRequest) -> Unit = {},
    private val supplyCheck: suspend (String) -> Unit = {},
) {
    private val log = DoseLog(queue, store, idGenerator, clock)

    /**
     * Mirror + queue one dose action. The outbox id is derived here from
     * `(medication, occurrence, action, snooze target)` so the notification and
     * the sheet always agree; [actionAtMs] pins a background action's `at` so a
     * worker retry derives the same snooze key.
     */
    suspend fun record(
        medicationId: String,
        scheduledAtMs: Long,
        action: DoseAction,
        note: String? = null,
        actionAtMs: Long = clock(),
    ): LocalDoseRow {
        val at = Instant.fromEpochMilliseconds(actionAtMs)
        val request =
            DoseActionRequest(
                medicationId = medicationId,
                scheduledAt = Instant.fromEpochMilliseconds(scheduledAtMs),
                action = action,
                at = at,
                note = note,
                zone = zone,
            )
        val snoozedUntilMs =
            SnoozeWindow
                .until(at)
                .toEpochMilliseconds()
                .takeIf { action == DoseAction.SNOOZED }
        val clientUuid = doseClientUuid(medicationId, scheduledAtMs, action, snoozedUntilMs)
        val row = log.record(connectionId, request, clientUuid)
        if (row.syncState != DoseSyncState.DEAD_LETTER) {
            reminderPolicy(DoseReminderRequest(medicationId, scheduledAtMs, action, row.snoozedUntilMs))
            if (action == DoseAction.TAKEN) runCatching { supplyCheck(medicationId) }
        }
        return row
    }

    /**
     * W2.3.3 — record that [scheduledAtMs] was due, without queueing anything.
     * Called by the reminder worker before it decides whether the local
     * notification is suppressed, so quiet hours never lose the occurrence.
     */
    suspend fun recordDue(
        medicationId: String,
        scheduledAtMs: Long,
    ) = log.recordDue(
        connectionId = connectionId,
        medicationId = medicationId,
        scheduledAt = Instant.fromEpochMilliseconds(scheduledAtMs),
        zone = zone,
    )

    /** Settle this connection's local dose rows against the outbox. */
    suspend fun reconcile() = log.reconcile(connectionId)

    companion object {
        /** Build a service bound to the saved credential, or null when not
         *  configured / Koin is not started (workers fail closed). */
        fun fromContext(context: Context): DoseActionService? {
            val appContext = context.applicationContext
            val credential = CredentialStore(appContext).load() ?: return null
            val koin = GlobalContext.getOrNull() ?: return null
            val client =
                runCatching {
                    BridgeClients.create(
                        baseUrl = credential.baseUrl,
                        integrationId = credential.integrationId,
                        apiSecret = credential.apiSecret,
                        allowCleartext = credential.allowCleartext,
                    )
                }.getOrNull() ?: return null
            val queue = koin.get<MutationQueueProvider>().forClient(client)
            val observationDb = koin.get<ObservationDatabase>()
            val store = RoomDoseRowStore(observationDb.doseEventDao())
            return DoseActionService(
                queue = queue,
                store = store,
                connectionId = credential.integrationId,
                zone = MedicationReminderResync.reminderZone(),
                reminderPolicy = { request -> applyReminderPolicy(appContext, request) },
                supplyCheck = { medicationId ->
                    SupplyAlerts.maybeNotify(
                        appContext,
                        observationDb.supplyDao(),
                        observationDb.doseEventDao(),
                        credential.integrationId,
                        medicationId,
                    )
                },
            )
        }

        /** Build a per-connection service from already-resolved pieces (a Route). */
        fun forConnection(
            queue: MutationQueue,
            dao: DoseEventDao,
            connectionId: String,
            context: Context,
            supplyDao: MedicationSupplyDao? = null,
        ): DoseActionService {
            val appContext = context.applicationContext
            return DoseActionService(
                queue = queue,
                store = RoomDoseRowStore(dao),
                connectionId = connectionId,
                zone = MedicationReminderResync.reminderZone(),
                reminderPolicy = { request -> applyReminderPolicy(appContext, request) },
                supplyCheck = { medicationId ->
                    if (supplyDao != null) {
                        SupplyAlerts.maybeNotify(appContext, supplyDao, dao, connectionId, medicationId)
                    }
                },
            )
        }

        private suspend fun applyReminderPolicy(
            context: Context,
            request: DoseReminderRequest,
        ) {
            val arm = DoseReminderPolicy.snoozeArm(request.action, request.scheduledAtMs, request.snoozedUntilMs)
            if (arm != null) {
                val dose =
                    MedicationReminderRepository(context)
                        .currentCachedSchedules()
                        .firstOrNull { it.medicationId == request.medicationId }
                if (dose != null) {
                    MedicationReminderScheduler.snooze(context, dose.medicationId, dose.name, dose.dosage, arm)
                } else {
                    SyncNotifications.postDoseActionFailed(context)
                }
            } else if (DoseReminderPolicy.cancelsSnooze(request.action)) {
                MedicationReminderScheduler.cancelSnooze(context, request.medicationId)
            }
        }
    }
}
