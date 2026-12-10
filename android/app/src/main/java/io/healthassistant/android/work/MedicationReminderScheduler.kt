package io.healthassistant.android.work

import android.content.Context
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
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
        doses.forEach { dose ->
            val atMs = nextArmedAtMs(nowMs, zone, dose.schedule) ?: return@forEach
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
