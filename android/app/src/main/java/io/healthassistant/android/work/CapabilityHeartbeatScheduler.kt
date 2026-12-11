package io.healthassistant.android.work

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * W2-exit — the daily capability heartbeat. The server's app-binding freshness
 * window is 7 days (`NOTIFICATION_APP_BOUND_FRESHNESS_DAYS`); without a beat the
 * server resumes its own `MEDICATION_REMINDER` while the device keeps firing
 * locally, so one dose produces two reminders. A unique, persisted, networked
 * daily job re-reports `reminders_enabled` and the IANA zone for the stored
 * endpoint, so the suppression state is restored with margin.
 *
 * A one-time beat is also requested on app start (the worker itself checks
 * staleness, so a fresh install does nothing) and when the clock/zone changes so
 * the server always has the current zone.
 */
object CapabilityHeartbeatScheduler {
    private const val PERIODIC_WORK = "ha_capability_heartbeat"
    private const val ONCE_WORK = "ha_capability_heartbeat_once"
    const val EXTRA_FORCE = "force"

    fun schedule(context: Context) {
        val request =
            PeriodicWorkRequestBuilder<CapabilityHeartbeatWorker>(1, TimeUnit.DAYS)
                .setConstraints(network())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_SECONDS, TimeUnit.SECONDS)
                .build()
        WorkManager
            .getInstance(context)
            .enqueueUniquePeriodicWork(PERIODIC_WORK, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    /** App start: the worker reports only if the last beat is older than the day. */
    fun requestIfStale(context: Context) {
        enqueueOnce(context, force = false)
    }

    /** A zone/clock change: re-report the current zone now, without waiting. */
    fun requestNow(context: Context) {
        enqueueOnce(context, force = true)
    }

    private fun enqueueOnce(
        context: Context,
        force: Boolean,
    ) {
        val request =
            OneTimeWorkRequestBuilder<CapabilityHeartbeatWorker>()
                .setConstraints(network())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_SECONDS, TimeUnit.SECONDS)
                .setInputData(Data.Builder().putBoolean(EXTRA_FORCE, force).build())
                .build()
        WorkManager
            .getInstance(context)
            .enqueueUniqueWork(ONCE_WORK, ExistingWorkPolicy.REPLACE, request)
    }

    private fun network(): Constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    private const val BACKOFF_SECONDS = 30L
}

class CapabilityHeartbeatWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val force = inputData.getBoolean(CapabilityHeartbeatScheduler.EXTRA_FORCE, false)
        val ok =
            if (force) {
                PushRegistration.refreshCapabilities(applicationContext)
            } else {
                PushRegistration.heartbeatIfStale(applicationContext)
            }
        return if (ok) Result.success() else Result.retry()
    }
}
