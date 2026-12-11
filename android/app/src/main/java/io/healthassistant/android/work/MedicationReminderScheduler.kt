package io.healthassistant.android.work

import android.content.Context
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import io.healthassistant.android.data.CredentialStore
import io.healthassistant.shared.reminders.MedicationSchedule
import io.healthassistant.shared.reminders.MedicationSchedules
import io.healthassistant.shared.reminders.ReminderDose
import kotlinx.datetime.TimeZone
import java.util.concurrent.TimeUnit
import kotlin.time.Instant

/**
 * W2.1 (medication reminders) — arms one time-bound [MedicationReminderWorker]
 * per medication at its **next derived dose instant** (from the record's window +
 * FHIR `frequency`, resolved in the one IANA zone). Absolute instants, not a
 * daily hour, are what make a DST transition produce exactly one reminder.
 *
 * [schedule] replaces the whole set: it cancels every dose work, then arms one
 * unique work per medication (REPLACE), so an edited schedule can never leave a
 * stale tick behind. Call it after a refresh, after a schedule edit drains, on
 * app launch and on a time/timezone change ([MedicationReminderTimeChangeReceiver]);
 * it no-ops (cancelling everything) when reminders are off. Because the instant
 * is derived from the zone at arming time, a zone change must re-arm — otherwise
 * a 09:00 dose would keep firing at the old zone's 09:00.
 */
object MedicationReminderScheduler {
    const val TAG = "ha_med_dose"
    const val SNOOZE_TAG = "ha_med_snooze"
    private const val WORK_PREFIX = "ha_med_dose_"
    private const val SNOOZE_WORK_PREFIX = "ha_med_snooze_"

    private fun connectionTag(
        kind: String,
        connectionId: String,
    ): String = "$kind:$connectionId"

    fun schedule(
        context: Context,
        enabled: Boolean,
        doses: List<ReminderDose>,
        zone: TimeZone,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val workManager = WorkManager.getInstance(context)
        val connectionId = CredentialStore(context).activeIntegrationId()
        workManager.cancelAllWorkByTag(TAG)
        if (!enabled || connectionId == null) return
        doses.forEach { dose ->
            val atMs = nextArmedAtMs(nowMs, zone, dose.schedule) ?: return@forEach
            val request =
                OneTimeWorkRequestBuilder<MedicationReminderWorker>()
                    .setInitialDelay((atMs - nowMs).coerceAtLeast(0L), TimeUnit.MILLISECONDS)
                    .setInputData(
                        Data
                            .Builder()
                            .putString(MedicationReminderWorker.EXTRA_MEDICATION_ID, dose.medicationId)
                            .putString(MedicationReminderWorker.EXTRA_CONNECTION_ID, connectionId)
                            .putString(MedicationReminderWorker.EXTRA_NAME, dose.name)
                            .putString(MedicationReminderWorker.EXTRA_DOSAGE, dose.dosage)
                            .putLong(MedicationReminderWorker.EXTRA_AT_MS, atMs)
                            .putLong(MedicationReminderWorker.EXTRA_SCHEDULED_AT_MS, atMs)
                            .build(),
                    ).addTag(TAG)
                    .addTag(connectionTag(TAG, connectionId))
                    .build()
            workManager.enqueueUniqueWork(WORK_PREFIX + dose.medicationId, ExistingWorkPolicy.REPLACE, request)
        }
    }

    /**
     * W2.2 fix 1 — arm the reminder for a snoozed occurrence at
     * `snoozed_until`, keeping `scheduled_at` at the original occurrence so the
     * dose row (and its `client_uuid`) stays the same one. A later snooze
     * replaces it; Taken/Skipped cancels it ([cancelSnooze]).
     */
    fun snooze(
        context: Context,
        medicationId: String,
        name: String,
        dosage: String?,
        arm: DoseReminderPolicy.SnoozeArm,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        if (name.isBlank()) return
        val connectionId = CredentialStore(context).activeIntegrationId() ?: return
        val request =
            OneTimeWorkRequestBuilder<MedicationReminderWorker>()
                .setInitialDelay((arm.fireAtMs - nowMs).coerceAtLeast(0L), TimeUnit.MILLISECONDS)
                .setInputData(
                    Data
                        .Builder()
                        .putString(MedicationReminderWorker.EXTRA_MEDICATION_ID, medicationId)
                        .putString(MedicationReminderWorker.EXTRA_CONNECTION_ID, connectionId)
                        .putString(MedicationReminderWorker.EXTRA_NAME, name)
                        .putString(MedicationReminderWorker.EXTRA_DOSAGE, dosage)
                        .putLong(MedicationReminderWorker.EXTRA_AT_MS, arm.fireAtMs)
                        .putLong(MedicationReminderWorker.EXTRA_SCHEDULED_AT_MS, arm.scheduledAtMs)
                        .build(),
                ).addTag(SNOOZE_TAG)
                .addTag(connectionTag(SNOOZE_TAG, connectionId))
                .build()
        WorkManager
            .getInstance(context)
            .enqueueUniqueWork(SNOOZE_WORK_PREFIX + medicationId, ExistingWorkPolicy.REPLACE, request)
    }

    /** Cancel a pending snooze for [medicationId] (a later Taken/Skipped won). */
    fun cancelSnooze(
        context: Context,
        medicationId: String,
    ) {
        WorkManager.getInstance(context).cancelUniqueWork(SNOOZE_WORK_PREFIX + medicationId)
    }

    /** Cancel the whole schedule (reminders switched off), snoozes included. */
    fun cancel(context: Context) {
        val workManager = WorkManager.getInstance(context)
        workManager.cancelAllWorkByTag(TAG)
        workManager.cancelAllWorkByTag(SNOOZE_TAG)
    }

    /** Cancel only one connection's dose and snooze work during its purge. */
    fun cancelConnection(
        context: Context,
        connectionId: String,
    ) {
        val workManager = WorkManager.getInstance(context)
        workManager.cancelAllWorkByTag(connectionTag(TAG, connectionId))
        workManager.cancelAllWorkByTag(connectionTag(SNOOZE_TAG, connectionId))
    }
}

/**
 * The epoch-ms instant to arm [schedule] at, derived in [zone]; `null` when the
 * prescription window has closed or the schedule can never fire. Pure and
 * JVM-tested: a zone change (or a new day) simply recomputes it.
 */
internal fun nextArmedAtMs(
    nowMs: Long,
    zone: TimeZone,
    schedule: MedicationSchedule,
): Long? =
    MedicationSchedules
        .nextDose(Instant.fromEpochMilliseconds(nowMs), zone, schedule)
        ?.time
        ?.toEpochMilliseconds()
