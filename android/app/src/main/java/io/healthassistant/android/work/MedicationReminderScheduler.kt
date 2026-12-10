package io.healthassistant.android.work

import android.content.Context
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import io.healthassistant.shared.reminders.MedicationSchedules
import io.healthassistant.shared.reminders.ReminderDose
import kotlinx.datetime.TimeZone
import java.util.concurrent.TimeUnit
import kotlin.time.Instant

/**
 * W2.1 (medication reminders) — arms one time-bound [MedicationReminderWorker]
 * per medication at its **next derived dose instant** (from the record's FHIR
 * `frequency`, resolved in the one IANA zone). Absolute instants, not a daily
 * hour, are what make a DST transition produce exactly one reminder.
 *
 * [schedule] replaces the whole set: it cancels every dose work, then arms one
 * unique work per medication (REPLACE), so an edited schedule can never leave a
 * stale tick behind. Call it after a refresh, after a schedule edit drains, and
 * on app launch; it no-ops (cancelling everything) when reminders are off.
 */
object MedicationReminderScheduler {
    const val TAG = "ha_med_dose"
    private const val WORK_PREFIX = "ha_med_dose_"

    fun schedule(
        context: Context,
        enabled: Boolean,
        doses: List<ReminderDose>,
        zone: TimeZone,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val workManager = WorkManager.getInstance(context)
        workManager.cancelAllWorkByTag(TAG)
        if (!enabled) return
        val now = Instant.fromEpochMilliseconds(nowMs)
        doses.forEach { dose ->
            val next = MedicationSchedules.nextDose(now, zone, dose.schedule) ?: return@forEach
            val atMs = next.time.toEpochMilliseconds()
            val request =
                OneTimeWorkRequestBuilder<MedicationReminderWorker>()
                    .setInitialDelay((atMs - nowMs).coerceAtLeast(0L), TimeUnit.MILLISECONDS)
                    .setInputData(
                        Data
                            .Builder()
                            .putString(MedicationReminderWorker.EXTRA_MEDICATION_ID, dose.medicationId)
                            .putString(MedicationReminderWorker.EXTRA_NAME, dose.name)
                            .putString(MedicationReminderWorker.EXTRA_DOSAGE, dose.dosage)
                            .putLong(MedicationReminderWorker.EXTRA_AT_MS, atMs)
                            .build(),
                    ).addTag(TAG)
                    .build()
            workManager.enqueueUniqueWork(WORK_PREFIX + dose.medicationId, ExistingWorkPolicy.REPLACE, request)
        }
    }

    /** Cancel the whole schedule (reminders switched off). */
    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelAllWorkByTag(TAG)
    }
}
