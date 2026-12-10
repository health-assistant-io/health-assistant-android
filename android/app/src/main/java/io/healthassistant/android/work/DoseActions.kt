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
import io.healthassistant.shared.doses.DoseAction
import io.healthassistant.shared.doses.DoseSyncState

/**
 * W2.2 fix 1 — the pure snooze policy: a Snoozed action with a future
 * `snoozed_until` arms a reminder at that instant while keeping the original
 * occurrence as `scheduled_at`; Taken/Skipped cancel any pending snooze. Pure so
 * it is JVM-tested without WorkManager. Invoked from
 * [io.healthassistant.android.data.DoseActionService.record], the choke point
 * every surface (notification and detail sheet) goes through.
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
 * W2.2 fix 2 — a failed enqueue must keep the reminder on screen so the tap can
 * be retried; only a successfully enqueued action dismisses it.
 */
object DoseActionDelivery {
    fun shouldCancelNotification(enqueued: Boolean): Boolean = enqueued
}

/**
 * W2.2.2 — the notification-action vocabulary shared by the reminder
 * notification, its [DoseActionReceiver] and the [DoseActionWorker].
 *
 * A notification action must not write inline (a broadcast has seconds to
 * return), so the receiver enqueues a worker; the worker writes through the
 * durable outbox and asks the existing sync pass to drain it. The outbox id is
 * derived inside [DoseActionService.record] from
 * `(medication, occurrence, action, snooze target)`, so the notification and the
 * sheet agree and a replay is one row (the server answers 200).
 */
object DoseActionIntents {
    const val EXTRA_MEDICATION_ID = "medication_id"
    const val EXTRA_SCHEDULED_AT_MS = "scheduled_at_ms"
    const val EXTRA_ACTION = "dose_action"

    /** The tap instant, pinned by the receiver so a worker retry derives the
     *  same `snoozed_until`/`client_uuid`. */
    const val EXTRA_ACTION_AT_MS = "action_at_ms"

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
 * WorkManager plumbing) and dismisses the reminder on success, returning
 * immediately. A failed enqueue keeps the notification and reports the failure.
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
        Log.i(TAG, "dose action from notification")
        val data =
            Data
                .Builder()
                .putString(DoseActionIntents.EXTRA_MEDICATION_ID, medicationId)
                .putLong(DoseActionIntents.EXTRA_SCHEDULED_AT_MS, scheduledAtMs)
                .putString(DoseActionIntents.EXTRA_ACTION, action)
                .putLong(DoseActionIntents.EXTRA_ACTION_AT_MS, System.currentTimeMillis())
                .build()
        val enqueued =
            runCatching {
                WorkManager
                    .getInstance(context)
                    .enqueue(OneTimeWorkRequestBuilder<DoseActionWorker>().setInputData(data).build())
            }
        if (enqueued.isFailure) {
            // Never silently drop and never dismiss the reminder: keep it so the
            // user can retry, and report the failure.
            Log.w(TAG, "dose action enqueue failed (${enqueued.exceptionOrNull()?.javaClass?.simpleName})")
            SyncNotifications.postDoseActionFailed(context)
            return
        }
        if (DoseActionDelivery.shouldCancelNotification(enqueued.isSuccess)) {
            runCatching {
                NotificationManagerCompat
                    .from(context)
                    .cancel(MedicationReminderNotifications.notificationId(medicationId, scheduledAtMs))
            }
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
 * ([DoseActionService.reconcile]). The reminder policy (arm/cancel) runs inside
 * `record`, so a notification action and a sheet action behave identically.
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
        val actionAtMs = inputData.getLong(DoseActionIntents.EXTRA_ACTION_AT_MS, System.currentTimeMillis())
        val service = DoseActionService.fromContext(applicationContext)
        if (service == null) {
            // Never a silent drop: no credential / DI means the tap is reported.
            SyncNotifications.postDoseActionFailed(applicationContext)
            return Result.success()
        }
        val row = service.record(medicationId, scheduledAtMs, action, actionAtMs = actionAtMs)
        if (row.syncState == DoseSyncState.DEAD_LETTER) {
            SyncNotifications.postDoseActionFailed(applicationContext)
        }
        SyncScheduler.syncNow(applicationContext)
        return Result.success()
    }
}
