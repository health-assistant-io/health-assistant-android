package io.healthassistant.android.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import io.healthassistant.android.data.AccessRevocationController
import io.healthassistant.android.data.CredentialStore
import org.koin.core.context.GlobalContext

/**
 * Periodic unsigned `GET /status` probe for a device that never opens the app
 * or drains the outbox. Only the server's typed `integration_revoked` code
 * purges; every other result (including 401) is left for the next retry.
 */
class BackgroundRevocationProbeWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val credentials = CredentialStore(applicationContext).loadAll()
        if (credentials.isEmpty()) return Result.success()
        val controller =
            GlobalContext.getOrNull()?.get<AccessRevocationController>()
                ?: return Result.retry()
        credentials.forEach { controller.probe(it) }
        return Result.success()
    }
}
