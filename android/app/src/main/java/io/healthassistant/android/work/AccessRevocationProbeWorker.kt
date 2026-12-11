package io.healthassistant.android.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import io.healthassistant.android.data.AccessRevocationController
import io.healthassistant.android.data.CredentialStore
import io.healthassistant.bridge.BridgeClient
import org.koin.core.context.GlobalContext

/**
 * Deferred confirmation of an `access_revoked` push while offline. The push
 * never purges by itself; when the device is online this worker runs the same
 * signed probe the receiver would, and the purge still requires the typed
 * `integration_revoked` code (a 401 is only attention, never deletion).
 */
class AccessRevocationProbeWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val connectionId = inputData.getString(KEY_CONNECTION_ID) ?: return Result.success()
        val credential =
            CredentialStore(applicationContext)
                .loadAll()
                .firstOrNull { it.integrationId == connectionId }
                ?: return Result.success()
        val controller =
            GlobalContext.getOrNull()?.get<AccessRevocationController>()
                ?: return Result.retry()
        val client =
            BridgeClient(
                baseUrl = credential.baseUrl,
                integrationId = credential.integrationId,
                apiSecret = credential.apiSecret,
            )
        return try {
            controller.probe(credential, client)
            Result.success()
        } finally {
            client.close()
        }
    }

    companion object {
        private const val KEY_CONNECTION_ID = "connection_id"

        fun enqueue(
            context: Context,
            connectionId: String,
        ) {
            val request =
                OneTimeWorkRequestBuilder<AccessRevocationProbeWorker>()
                    .setInputData(workDataOf(KEY_CONNECTION_ID to connectionId))
                    .setConstraints(
                        Constraints
                            .Builder()
                            .setRequiredNetworkType(NetworkType.CONNECTED)
                            .build(),
                    ).build()
            WorkManager
                .getInstance(context)
                .enqueueUniqueWork("ha_revocation_probe_$connectionId", ExistingWorkPolicy.REPLACE, request)
        }
    }
}
