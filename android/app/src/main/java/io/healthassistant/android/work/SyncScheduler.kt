package io.healthassistant.android.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.healthassistant.android.settings.SyncSettingsRepository
import java.util.concurrent.TimeUnit

/** Schedules the [SyncWorker]: a periodic network-constrained drain + an on-demand
 * expedited "Sync now". Both passes enqueue the single drain chain, so WorkManager
 * never runs two drains side by side. Also schedules the [PullSyncWorker] (Phase G — two-way
 * incremental pull of server-side clinical mutations via `GET /changes`) and
 * the [DocumentCacheEvictor] (offline-first M4 — daily document byte-cache
 * size enforcement). */
object SyncScheduler {
    private const val PERIODIC = "ha_sync_periodic"

    /** One unique name for the on-demand chain; [SyncWorker.drainLock] is the
     *  process-wide gate that also serializes it against the periodic pass. */
    private const val DRAIN = "ha_sync_drain"
    private const val PULL_PERIODIC = "ha_pull_periodic"
    private const val PULL_ON_DEMAND = "ha_pull_now"
    private const val DOC_EVICTOR_PERIODIC = "ha_doc_evictor_periodic"
    private const val WIDGET_REFRESH_PERIODIC = "ha_widget_refresh_periodic"
    private const val REVOCATION_PROBE_PERIODIC = "ha_revocation_probe_periodic"

    private val networkConstraint =
        Constraints
            .Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

    suspend fun schedulePeriodic(context: Context) {
        schedulePeriodic(context, SyncSettingsRepository(context).current().syncIntervalMinutes)
    }

    fun schedulePeriodic(
        context: Context,
        intervalMinutes: Int,
    ) {
        when (val action = periodicSyncAction(intervalMinutes)) {
            PeriodicSyncAction.Cancel ->
                WorkManager.getInstance(context).cancelUniqueWork(PERIODIC)
            is PeriodicSyncAction.Schedule -> {
                val request =
                    PeriodicWorkRequestBuilder<PeriodicDrainTriggerWorker>(action.intervalMinutes.toLong(), TimeUnit.MINUTES)
                        .setConstraints(networkConstraint)
                        .build()
                WorkManager
                    .getInstance(context)
                    .enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, request)
            }
        }
    }

    fun syncNow(context: Context) {
        // KEEP: a "Sync now" tap does NOT cancel an in-flight sync (the running
        // pass continues; the tap is a no-op while one is already in progress).
        enqueue<SyncWorker>(context, DRAIN, ExistingWorkPolicy.KEEP)
    }

    /** Chain another pass from the worker itself (more backlog / more history to
     *  backfill). APPEND_OR_REPLACE attaches as a continuation of the running work
     *  so it never cancels the in-flight pass. [initialDelayMs] defers the chained
     *  pass (e.g. the 429 rate-limit cooldown). */
    fun syncContinue(
        context: Context,
        initialDelayMs: Long = 0L,
    ) {
        enqueue<SyncWorker>(context, DRAIN, ExistingWorkPolicy.APPEND_OR_REPLACE, initialDelayMs)
    }

    /** Phase G — schedule the periodic `/changes` pull (30 min, network-constrained).
     *  KEEP so re-launching the app does not reset the cadence. The period is
     *  deliberately longer than the push worker's 15 min — the pull is a
     *  best-effort refresh, not a backlog drain. */
    fun schedulePullPeriodic(context: Context) {
        val request =
            PeriodicWorkRequestBuilder<PullSyncWorker>(30, TimeUnit.MINUTES)
                .setConstraints(networkConstraint)
                .build()
        WorkManager
            .getInstance(context)
            .enqueueUniquePeriodicWork(PULL_PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** Periodic unsigned `/status` probe so a device that never syncs still
     *  learns about a typed `integration_revoked` and purges. */
    fun scheduleRevocationProbe(context: Context) {
        val request =
            PeriodicWorkRequestBuilder<BackgroundRevocationProbeWorker>(15, TimeUnit.MINUTES)
                .setConstraints(networkConstraint)
                .build()
        WorkManager
            .getInstance(context)
            .enqueueUniquePeriodicWork(REVOCATION_PROBE_PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** Offline-first M4 — daily eviction of the document byte cache (no
     *  constraints: eviction is disk-only, never network). */
    fun scheduleDocumentEvictor(context: Context) {
        val request =
            PeriodicWorkRequestBuilder<DocumentCacheEvictor>(1, TimeUnit.DAYS).build()
        WorkManager
            .getInstance(context)
            .enqueueUniquePeriodicWork(DOC_EVICTOR_PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** M4 (widgets) — periodic re-render of the home-screen widgets from the
     *  observation cache (30 min, KEEP, no constraints: cache reads are
     *  disk-only). Matches the pull cadence — the widgets can never be
     *  fresher than what the sync workers landed, so refreshing more often
     *  would only burn battery; the [WidgetRefresher] itself is additionally
     *  rate-capped to one pass per minute. */
    fun scheduleWidgetRefresh(context: Context) {
        val request =
            PeriodicWorkRequestBuilder<io.healthassistant.android.widget.WidgetRefresher>(30, TimeUnit.MINUTES).build()
        WorkManager
            .getInstance(context)
            .enqueueUniquePeriodicWork(WIDGET_REFRESH_PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** Phase G — on-demand pull (pull-to-refresh on Home/Today/Inbox). KEEP: a
     *  refresh tap does not cancel an in-flight pull. */
    fun pullNow(context: Context) {
        enqueue<PullSyncWorker>(context, PULL_ON_DEMAND, ExistingWorkPolicy.KEEP)
    }

    private inline fun <reified T : ListenableWorker> enqueue(
        context: Context,
        name: String,
        policy: ExistingWorkPolicy,
        initialDelayMs: Long = 0L,
    ) {
        val request =
            OneTimeWorkRequestBuilder<T>()
                .setConstraints(networkConstraint)
                .setInitialDelay(initialDelayMs, TimeUnit.MILLISECONDS)
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()
        WorkManager.getInstance(context).enqueueUniqueWork(name, policy, request)
    }
}

/**
 * Periodic cadence trigger. It does not drain itself: it enqueues the one
 * [SyncWorker] drain chain, so the periodic and on-demand passes share one
 * unique work name and can never be scheduled concurrently.
 */
class PeriodicDrainTriggerWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        SyncScheduler.syncNow(applicationContext)
        return Result.success()
    }
}
