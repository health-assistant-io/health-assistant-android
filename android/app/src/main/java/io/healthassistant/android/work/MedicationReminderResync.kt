package io.healthassistant.android.work

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.healthassistant.android.data.CredentialStore
import io.healthassistant.android.data.MedicationReminderRepository
import io.healthassistant.shared.bridge.BridgeClients
import io.healthassistant.shared.reminders.ReminderDose
import io.healthassistant.shared.reminders.ReminderRecords
import io.healthassistant.shared.reminders.resolveReminderZone
import kotlinx.datetime.TimeZone
import org.koin.core.context.GlobalContext

/**
 * W2.1 — the one place that turns medication **records** into armed reminders.
 *
 * It reads the stored medication records from the bridge (`GET /medications`,
 * falling back to the cached derivation when offline), derives each schedule
 * from the record's FHIR `frequency`, window and PRN marker
 * ([ReminderRecords]), caches the result for offline firing, and hands the
 * schedules to [MedicationReminderScheduler]. It never reads or writes a server
 * trigger: the record is the single schedule source, and an edit goes through
 * `PUT /medications/{id}` so the server rebuilds its own triggers.
 */
object MedicationReminderResync {
    private const val WORK_NAME = "ha_med_resync"

    /** Ask the background worker to refresh the schedule (app launch, after an
     *  edit drains, after the master toggle changes). */
    fun request(context: Context) {
        WorkManager
            .getInstance(context)
            .enqueueUniqueWork(
                WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<MedicationReminderSyncWorker>().build(),
            )
    }

    suspend fun refreshAndSchedule(
        context: Context,
        repo: MedicationReminderRepository,
    ) {
        if (!repo.currentPrefs().enabled) {
            repo.cacheSchedules(emptyList())
            MedicationReminderScheduler.cancel(context)
            return
        }
        val doses = loadDoses(context, repo)
        repo.cacheSchedules(doses)
        MedicationReminderScheduler.schedule(
            context = context,
            enabled = true,
            doses = doses,
            zone = reminderZone(),
        )
    }

    private suspend fun loadDoses(
        context: Context,
        repo: MedicationReminderRepository,
    ): List<ReminderDose> {
        val credential = CredentialStore(context).load() ?: return repo.currentCachedSchedules()
        val client =
            runCatching {
                BridgeClients.create(
                    baseUrl = credential.baseUrl,
                    integrationId = credential.integrationId,
                    apiSecret = credential.apiSecret,
                    allowCleartext = credential.allowCleartext,
                )
            }.getOrNull() ?: return repo.currentCachedSchedules()
        return try {
            // The stored records, not the typed DTO: the PRN marker and the
            // prescription window live on the raw bridge dict (see
            // ReminderRecords).
            val body = client.requestText("GET", "/medications")
            ReminderRecords
                .fromBridgeBody(body)
                .filter { it.schedule.active && it.schedule.hasSchedule }
        } catch (e: Exception) {
            // BRG-014: the class only — never a payload value in the log.
            Log.w(TAG, "schedule refresh failed (${e.javaClass.simpleName}); using the cached schedule")
            repo.currentCachedSchedules()
        }
    }

    /** The one resolved IANA zone the schedule is derived in (device today). */
    fun reminderZone(): TimeZone =
        resolveReminderZone(
            userZoneId = null,
            tenantZoneId = null,
            deviceZoneId = TimeZone.currentSystemDefault().id,
        )

    private const val TAG = "HAMedReminder"
}

/** W2.1 — the background entry point for [MedicationReminderResync]. */
class MedicationReminderSyncWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val koin = GlobalContext.getOrNull() ?: return Result.retry()
        val repo: MedicationReminderRepository = koin.get()
        MedicationReminderResync.refreshAndSchedule(applicationContext, repo)
        return Result.success()
    }
}
