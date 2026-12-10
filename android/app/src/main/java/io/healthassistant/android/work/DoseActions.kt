package io.healthassistant.android.work

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.healthassistant.android.data.DoseActionService
import io.healthassistant.android.data.MedicationReminderRepository
import io.healthassistant.shared.doses.DoseAction
import io.healthassistant.shared.doses.DoseSyncState
import io.healthassistant.shared.doses.doseClientUuid

/**
 * W2.2 fix 1 — the pure snooze policy: a Snoozed action with a future
 * `snoozed_until` arms a reminder at that instant while keeping the original
 * occurrence as `scheduled_at`; Taken/Skipped cancel any pending snooze. Pure so
 * it is JVM-tested without WorkManager.
 */
object DoseReminderPolicy {
    data class SnoozeArm(
        val fireAtMs: Long,
        val scheduledAtMs: Long,
    )

    fun snoozeArm(
        action: DoseAction,
        scheduledAtMs: Long,
        snoozedUntilMs: Long?,
    ): SnoozeArm? =
        if (action == DoseAction.SNOOZED && snoozedUntilMs != null && snoozedUntilMs > scheduledAtMs) {
            SnoozeArm(fireAtMs = snoozedUntilMs, scheduledAtMs = scheduledAtMs)
        } else {
            null
        }

    fun cancelsSnooze(action: DoseAction): Boolean = action != DoseAction.SNOOZED
}

/**
 * W2.2.2 — the notification-action vocabulary shared by the reminder
 * notification, its [DoseActionReceiver] and the [DoseActionWorker].
 *
 * A notification action must not write inline (a broadcast has seconds to
 * return), so the receiver enqueues a worker; the worker writes through the
 * durable outbox and asks the existing sync pass to drain it. The client UUID is
 * derived from `(medication, dose instant, action)`, so a duplicated delivery of
 * the same pending intent is the *same* outbox id and therefore one row — the
 * server answers 200 with the row it already has (W2.2.3).
 */
object DoseActionIntents {
    const val EXTRA_MEDICATION_ID = "medication_id"
    const val EXTRA_SCHEDULED_AT_MS = "scheduled_at_ms"
    const val EXTRA_ACTION = "dose_action"
    const val EXTRA_CLIENT_UUID = "client_uuid"

    fun clientUuid(
        medicationId: String,
        scheduledAtMs: Long,
        action: DoseAction,
    ): String = doseClientUuid(medicationId, scheduledAtMs, action)

    fun pendingIntent(
        context: Context,
        medicationId: String,
        scheduledAtMs: Long,
        action: DoseAction,
    ): PendingIntent {
        val intent =
            Intent(context, DoseActionReceiver::class.java)
                .putExtra(EXTRA_MEDICATION_ID, medicationId)
                .putExtra(EXTRA_SCHEDULED_AT_MS, scheduledAtMs)
                .putExtra(EXTRA_ACTION, action.name)
                .putExtra(EXTRA_CLIENT_UUID, clientUuid(medicationId, scheduledAtMs, action))
        val requestCode = "$medicationId@$scheduledAtMs#${action.name}".hashCode()
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}

/**
 * W2.2.2 — receives a Taken / Skipped / Snooze tap from the reminder
 * notification. It enqueues the durable [DoseActionWorker] (the app's existing
 * WorkManager plumbing) and dismisses the reminder, returning immediately.
 */
class DoseActionReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val medicationId = intent.getStringExtra(DoseActionIntents.EXTRA_MEDICATION_ID) ?: return
        val scheduledAtMs = intent.getLongExtra(DoseActionIntents.EXTRA_SCHEDULED_AT_MS, 0L)
        if (scheduledAtMs <= 0L) return
        val action = intent.getStringExtra(DoseActionIntents.EXTRA_ACTION) ?: return
        val clientUuid =
            intent.getStringExtra(DoseActionIntents.EXTRA_CLIENT_UUID)
                ?: return
        Log.i(TAG, "dose action from notification")
        val data =
            Data
                .Builder()
                .putString(DoseActionIntents.EXTRA_MEDICATION_ID, medicationId)
                .putLong(DoseActionIntents.EXTRA_SCHEDULED_AT_MS, scheduledAtMs)
                .putString(DoseActionIntents.EXTRA_ACTION, action)
                .putString(DoseActionIntents.EXTRA_CLIENT_UUID, clientUuid)
                .build()
        runCatching {
            WorkManager
                .getInstance(context)
                .enqueue(OneTimeWorkRequestBuilder<DoseActionWorker>().setInputData(data).build())
        }
        runCatching {
            NotificationManagerCompat
                .from(context)
                .cancel(MedicationReminderNotifications.notificationId(medicationId, scheduledAtMs))
        }
    }

    private companion object {
        const val TAG = "HADoseAction"
    }
}

/**
 * W2.2.2 — writes one dose action through the durable outbox, then wakes the
 * existing sync pass to send it. A rejected event lands in the outbox dead-letter
 * surface with its reason; the local mirror's state is settled by the sync pass
 * ([DoseActionService.reconcile]).
 */
class DoseActionWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val medicationId = inputData.getString(DoseActionIntents.EXTRA_MEDICATION_ID) ?: return Result.success()
        val scheduledAtMs = inputData.getLong(DoseActionIntents.EXTRA_SCHEDULED_AT_MS, 0L)
        if (scheduledAtMs <= 0L) return Result.success()
        val action =
            inputData
                .getString(DoseActionIntents.EXTRA_ACTION)
                ?.let { runCatching { DoseAction.valueOf(it) }.getOrNull() }
                ?: return Result.success()
        val clientUuid = inputData.getString(DoseActionIntents.EXTRA_CLIENT_UUID)
        val service = DoseActionService.fromContext(applicationContext)
        if (service == null) {
            // Never a silent drop: no credential / DI means the tap is reported.
            SyncNotifications.postDoseActionFailed(applicationContext)
            return Result.success()
        }
        val row = service.record(medicationId, scheduledAtMs, action, clientUuid)
        if (row.syncState == DoseSyncState.DEAD_LETTER) {
            SyncNotifications.postDoseActionFailed(applicationContext)
        } else {
            applyReminderPolicy(medicationId, scheduledAtMs, action, row.snoozedUntilMs)
        }
        SyncScheduler.syncNow(applicationContext)
        return Result.success()
    }

    /** W2.2 fix 1 — a snooze re-arms at `snoozed_until`; Taken/Skipped cancels it. */
    private suspend fun applyReminderPolicy(
        medicationId: String,
        scheduledAtMs: Long,
        action: DoseAction,
        snoozedUntilMs: Long?,
    ) {
        val arm = DoseReminderPolicy.snoozeArm(action, scheduledAtMs, snoozedUntilMs)
        if (arm != null) {
            val dose =
                MedicationReminderRepository(applicationContext)
                    .currentCachedSchedules()
                    .firstOrNull { it.medicationId == medicationId }
            if (dose != null) {
                MedicationReminderScheduler.snooze(
                    context = applicationContext,
                    medicationId = dose.medicationId,
                    name = dose.name,
                    dosage = dose.dosage,
                    arm = arm,
                )
            } else {
                // No cached schedule to title the reminder: never silently drop.
                SyncNotifications.postDoseActionFailed(applicationContext)
            }
        } else if (DoseReminderPolicy.cancelsSnooze(action)) {
            MedicationReminderScheduler.cancelSnooze(applicationContext, medicationId)
        }
    }
}
