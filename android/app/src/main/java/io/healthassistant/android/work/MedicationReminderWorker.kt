package io.healthassistant.android.work

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import io.healthassistant.android.HAApplication
import io.healthassistant.android.R
import io.healthassistant.android.data.MedicationReminderRepository
import io.healthassistant.shared.doses.DoseAction
import org.koin.core.context.GlobalContext

/**
 * W2.1 (medication reminders) — fires **one** dose reminder.
 *
 * The scheduler arms this worker at the exact instant of a dose derived from the
 * medication record ([MedicationReminderScheduler]); the worker posts the
 * notification for that dose and then re-derives and re-arms the schedule. The
 * notification is deliberately action-free: "taken"/"snooze" write a synced dose
 * event and are W2.2's.
 *
 * A stable notification id per (medication, dose instant) means a duplicated run
 * replaces the same notification instead of stacking a second one.
 */
class MedicationReminderWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val koin = GlobalContext.getOrNull() ?: return Result.retry()
        val repo: MedicationReminderRepository = koin.get()
        if (!repo.currentPrefs().enabled) {
            MedicationReminderScheduler.cancel(applicationContext)
            return Result.success()
        }

        val medicationId = inputData.getString(EXTRA_MEDICATION_ID) ?: return Result.success()
        val name = inputData.getString(EXTRA_NAME)?.takeIf { it.isNotBlank() } ?: return Result.success()
        val dosage = inputData.getString(EXTRA_DOSAGE)
        val atMs = inputData.getLong(EXTRA_AT_MS, 0L)
        if (atMs <= 0L) return Result.success()
        val scheduledAtMs = inputData.getLong(EXTRA_SCHEDULED_AT_MS, atMs)

        // WorkManager may run early in edge cases; never fire a dose ahead of time.
        if (System.currentTimeMillis() < atMs - EARLY_TOLERANCE_MS) return Result.retry()

        Log.i(TAG, "posting one scheduled medication reminder")
        MedicationReminderNotifications.postDose(applicationContext, medicationId, name, dosage, atMs, scheduledAtMs)
        MedicationReminderResync.refreshAndSchedule(applicationContext, repo)
        return Result.success()
    }

    companion object {
        const val EXTRA_MEDICATION_ID = "medication_id"
        const val EXTRA_NAME = "name"
        const val EXTRA_DOSAGE = "dosage"
        const val EXTRA_AT_MS = "at_ms"

        /** The occurrence the actions target. Defaults to [EXTRA_AT_MS] for a
         *  regular dose; a snooze re-fire fires at `snoozed_until` but keeps the
         *  original occurrence so the dose row/`client_uuid` stay the same. */
        const val EXTRA_SCHEDULED_AT_MS = "scheduled_at_ms"

        private const val TAG = "HAMedReminder"
        private const val EARLY_TOLERANCE_MS = 60_000L
    }
}

/**
 * W2.1 + W2.2 — posts the reminder notification for one derived dose. W2.1 left
 * it action-free; W2.2.2 adds Taken / Skipped / Snooze, each a synced dose event
 * (the snooze carries `snoozed_until`). The notification still opens the app.
 */
object MedicationReminderNotifications {
    const val CHANNEL = HAApplication.CHANNEL_MEDICATION

    @SuppressLint("MissingPermission")
    fun postDose(
        context: Context,
        medicationId: String,
        name: String,
        dosage: String?,
        atMs: Long,
        scheduledAtMs: Long = atMs,
    ) {
        val notifId = notificationId(medicationId, scheduledAtMs)
        val contentIntent =
            PendingIntent.getActivity(
                context,
                notifId,
                context.packageManager.getLaunchIntentForPackage(context.packageName),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val notif =
            NotificationCompat
                .Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle(context.getString(R.string.medication_reminder_title, name))
                .setContentText(
                    dosage?.takeIf { it.isNotBlank() }
                        ?: context.getString(R.string.medication_reminder_body, name),
                ).setContentIntent(contentIntent)
                .addAction(doseAction(context, medicationId, scheduledAtMs, DoseAction.TAKEN, R.string.dose_action_taken))
                .addAction(doseAction(context, medicationId, scheduledAtMs, DoseAction.SKIPPED, R.string.dose_action_skipped))
                .addAction(doseAction(context, medicationId, scheduledAtMs, DoseAction.SNOOZED, R.string.dose_action_snooze))
                .setAutoCancel(true)
                .build()
        runCatching { NotificationManagerCompat.from(context).notify(notifId, notif) }
    }

    /** W2.2.2 — one synced dose action: a broadcast the [DoseActionReceiver] turns
     *  into a durable outbox write (taken / skipped / snoozed). */
    private fun doseAction(
        context: Context,
        medicationId: String,
        scheduledAtMs: Long,
        action: DoseAction,
        label: Int,
    ): NotificationCompat.Action =
        NotificationCompat.Action(
            actionIcon(action),
            context.getString(label),
            DoseActionIntents.pendingIntent(context, medicationId, scheduledAtMs, action),
        )

    private fun actionIcon(action: DoseAction): Int =
        when (action) {
            DoseAction.TAKEN -> android.R.drawable.checkbox_on_background
            DoseAction.SKIPPED -> android.R.drawable.ic_menu_close_clear_cancel
            DoseAction.SNOOZED -> android.R.drawable.ic_menu_recent_history
        }

    /** Stable id per (medication, dose instant) — never per run. */
    fun notificationId(
        medicationId: String,
        atMs: Long,
    ): Int = "$medicationId@$atMs".hashCode()
}
