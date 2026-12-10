package io.healthassistant.android.work

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/** Retries a failed push-capability refresh with exponential backoff on the
 *  existing WorkManager path (network-constrained, survives process death). */
object CapabilityRefreshScheduler {
    private const val WORK_NAME = "ha_capability_refresh"
    private const val BACKOFF_SECONDS = 30L

    fun retry(context: Context) {
        val request =
            OneTimeWorkRequestBuilder<CapabilityRefreshWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_SECONDS, TimeUnit.SECONDS)
                .build()
        WorkManager
            .getInstance(context)
            .enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.REPLACE, request)
    }
}

class CapabilityRefreshWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result =
        if (PushRegistration.refreshCapabilities(applicationContext)) {
            Result.success()
        } else {
            Result.retry()
        }
}
