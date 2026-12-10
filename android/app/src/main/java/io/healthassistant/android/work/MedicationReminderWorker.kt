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

        // WorkManager may run early in edge cases; never fire a dose ahead of time.
        if (System.currentTimeMillis() < atMs - EARLY_TOLERANCE_MS) return Result.retry()

        Log.i(TAG, "posting one scheduled medication reminder")
        MedicationReminderNotifications.postDose(applicationContext, medicationId, name, dosage, atMs)
        MedicationReminderResync.refreshAndSchedule(applicationContext, repo)
        return Result.success()
    }

    companion object {
        const val EXTRA_MEDICATION_ID = "medication_id"
        const val EXTRA_NAME = "name"
        const val EXTRA_DOSAGE = "dosage"
        const val EXTRA_AT_MS = "at_ms"

        private const val TAG = "HAMedReminder"
        private const val EARLY_TOLERANCE_MS = 60_000L
    }
}

/**
 * W2.1 — posts the reminder notification for one derived dose. No actions: a
 * dose action needs a synced dose event (W2.2), so the reminder stays
 * informational and opens the app.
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
    ) {
        val notifId = notificationId(medicationId, atMs)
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
                .setAutoCancel(true)
                .build()
        runCatching { NotificationManagerCompat.from(context).notify(notifId, notif) }
    }

    /** Stable id per (medication, dose instant) — never per run. */
    fun notificationId(
        medicationId: String,
        atMs: Long,
    ): Int = "$medicationId@$atMs".hashCode()
}
