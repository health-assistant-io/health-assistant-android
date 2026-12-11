package io.healthassistant.android.work

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import io.healthassistant.android.R
import io.healthassistant.android.data.ConnectionNotificationLedger
import io.healthassistant.android.data.CredentialStore
import io.healthassistant.android.data.DoseActionService
import io.healthassistant.android.data.MedicationReminderRepository
import io.healthassistant.android.notifications.NotificationChannels
import io.healthassistant.shared.doses.DoseAction
import org.koin.core.context.GlobalContext

/**
 * W2.1 (medication reminders) — fires **one** dose reminder.
 *
 * The scheduler arms this worker at the exact instant of a dose derived from the
 * medication record ([MedicationReminderScheduler]); the worker records the due
 * occurrence locally, posts the notification for that dose, and then re-derives
 * and re-arms the schedule. The notification is action-free here: "taken"/"snooze"
 * write a synced dose event and are W2.2's.
 *
 * W2.3.3 — a local quiet window suppresses only the notification: the due
 * occurrence is still recorded, so adherence and escalation stay honest.
 * W2.4 — the copy is generic unless the patient opts in to names on the lock
 * screen; the notification is `VISIBILITY_SECRET` otherwise.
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
        val expectedConnectionId = inputData.getString(EXTRA_CONNECTION_ID)
        val activeConnectionId = CredentialStore(applicationContext).activeIntegrationId()
        if (!shouldFire(expectedConnectionId, activeConnectionId)) return Result.success()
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

        val content =
            ReminderCopy.content(
                showNames = repo.currentLockScreenNames(),
                genericTitle = applicationContext.getString(R.string.medication_reminder_generic_title),
                genericBody = applicationContext.getString(R.string.medication_reminder_generic_body),
                specificTitle = applicationContext.getString(R.string.medication_reminder_title, name),
                specificBody =
                    dosage?.takeIf { it.isNotBlank() }
                        ?: applicationContext.getString(R.string.medication_reminder_body, name),
            )
        val doseService = DoseActionService.fromContext(applicationContext)
        val outcome =
            MedicationReminderTick.run(
                enabled = true,
                quietHours = repo.currentQuietHours(),
                nowMs = System.currentTimeMillis(),
                zone = MedicationReminderResync.reminderZone(),
                kindId = "medication",
                source = "scheduled",
                recordDue = { doseService?.recordDue(medicationId, scheduledAtMs) },
                post = {
                    MedicationReminderNotifications.postDose(
                        applicationContext,
                        medicationId,
                        content,
                        atMs,
                        scheduledAtMs,
                    )
                },
            )
        Log.i(TAG, "dose tick recorded=${outcome.recordedDue} posted=${outcome.posted}")
        MedicationReminderResync.refreshAndSchedule(applicationContext, repo)
        return Result.success()
    }

    companion object {
        const val EXTRA_MEDICATION_ID = "medication_id"
        const val EXTRA_CONNECTION_ID = "connection_id"
        const val EXTRA_NAME = "name"
        const val EXTRA_DOSAGE = "dosage"
        const val EXTRA_AT_MS = "at_ms"

        /** The occurrence the actions target. Defaults to [EXTRA_AT_MS] for a
         *  regular dose; a snooze re-fire fires at `snoozed_until` but keeps the
         *  original occurrence so the dose row/`client_uuid` stay the same. */
        const val EXTRA_SCHEDULED_AT_MS = "scheduled_at_ms"

        private const val TAG = "HAMedReminder"
        private const val EARLY_TOLERANCE_MS = 60_000L

        internal fun shouldFire(
            expectedConnectionId: String?,
            activeConnectionId: String?,
        ): Boolean = activeConnectionId != null && (expectedConnectionId == null || expectedConnectionId == activeConnectionId)
    }
}

/**
 * W2.1 + W2.2 — posts the reminder notification for one derived dose. W2.1 left
 * it action-free; W2.2.2 adds Taken / Skipped / Snooze, each a synced dose event
 * (the snooze carries `snoozed_until`). The notification still opens the app.
 */
object MedicationReminderNotifications {
    val CHANNEL: String get() = NotificationChannels.MEDICATION.id

    @SuppressLint("MissingPermission")
    fun postDose(
        context: Context,
        medicationId: String,
        content: ReminderContent,
        atMs: Long,
        scheduledAtMs: Long = atMs,
    ) {
        // The dose identity is the scheduled occurrence, not the fire instant.
        val notifId = notificationId(medicationId, scheduledAtMs)
        val spec = NotificationChannels.MEDICATION
        val notif =
            NotificationCompat
                .Builder(context, spec.id)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle(content.title)
                .setContentText(content.text)
                .setVisibility(
                    if (content.visibility == ReminderVisibility.PUBLIC) {
                        NotificationCompat.VISIBILITY_PUBLIC
                    } else {
                        NotificationCompat.VISIBILITY_SECRET
                    },
                ).setContentIntent(NotificationChannels.contentIntent(context, spec, notifId))
                .addAction(doseAction(context, medicationId, scheduledAtMs, DoseAction.TAKEN, R.string.dose_action_taken))
                .addAction(doseAction(context, medicationId, scheduledAtMs, DoseAction.SKIPPED, R.string.dose_action_skipped))
                .addAction(doseAction(context, medicationId, scheduledAtMs, DoseAction.SNOOZED, R.string.dose_action_snooze))
                .setAutoCancel(true)
                .build()
        runCatching { NotificationManagerCompat.from(context).notify(notifId, notif) }
        ConnectionNotificationLedger.recordForActive(context, notifId)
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
