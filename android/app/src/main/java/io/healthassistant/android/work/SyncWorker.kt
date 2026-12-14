package io.healthassistant.android.work

import android.content.Context
import android.os.Build
import android.util.Log
import androidx.health.connect.client.HealthConnectClient
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import io.healthassistant.android.alerts.AlertEngineHost
import io.healthassistant.android.data.AccessRevocationController
import io.healthassistant.android.data.ConnectionScopedSender
import io.healthassistant.android.data.CredentialStore
import io.healthassistant.android.data.DoseActionService
import io.healthassistant.android.data.EncryptedStagedFileStore
import io.healthassistant.android.data.LargeDocumentFiles
import io.healthassistant.android.monitoring.SyncMonitorRepository
import io.healthassistant.android.monitoring.SyncStatus
import io.healthassistant.android.settings.BackgroundReadPermission
import io.healthassistant.android.settings.BackgroundReadPolicy
import io.healthassistant.android.settings.HealthConnectPermissions
import io.healthassistant.android.settings.SyncHistoryWindow
import io.healthassistant.android.settings.SyncSettings
import io.healthassistant.android.settings.SyncSettingsRepository
import io.healthassistant.android.source.SourceRegistry
import io.healthassistant.shared.bridge.BridgeClients
import io.healthassistant.shared.healthconnect.HcType
import io.healthassistant.shared.source.HcCursorState
import io.healthassistant.shared.source.HealthDataSource
import io.healthassistant.shared.sync.BridgeSyncSender
import io.healthassistant.shared.sync.HealthSyncPipeline
import io.healthassistant.shared.sync.OutboxItem
import io.healthassistant.shared.sync.OutboxStore
import io.healthassistant.shared.sync.SyncCoordinator
import io.healthassistant.shared.sync.SyncItems
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.koin.core.Koin
import org.koin.core.context.GlobalContext

/**
 * Background drain of the outbox + Health Connect source read (Phases D/E) +
 * the Phase G efficiency + progress work. One `doWork()` invocation now:
 *
 * 1. Reads every sync-enabled source (cursors default to the user's chosen
 *    history window ago
 *    on the first sync so a fresh install never floods the outbox with the
 *    device's entire history), enqueuing one `/sync` item per record.
 * 2. **Drains in a loop** — claim → send batches of 200 until the outbox is
 *    empty or [DRAIN_BUDGET_MS] elapses, then chains another one-time run if
 *    items remain. This is why a 70k-item backlog clears in minutes, not days.
 * 3. Reports **live progress** (processed/total + per-biomarker synced/failed)
 *    to the shared [SyncMonitorRepository] after every batch, so the Monitoring
 *    dashboard's progress bar updates in real time.
 *
 * A completed pass returns success — the periodic schedule + per-item
 * `nextAttemptAt` + the self-reschedule own cadence; failures surface as a
 * `SyncStatus.Error` on the monitor, not as WorkManager retries. If the
 * injected encrypted outbox is unavailable the run fails closed instead of
 * falling back to a plaintext store.
 */
class SyncWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = drainLock.withLock { drainOnce() }

    private suspend fun drainOnce(): Result {
        val credentialStore = CredentialStore(applicationContext)
        val credential =
            credentialStore.load()
                ?: return Result.success() // no connection → nothing to sync

        val koin = GlobalContext.getOrNull()
        val outbox =
            resolveOutbox(koin)
                ?: run {
                    // Fail closed: the outbox holds patient data and must stay in
                    // the SQLCipher-backed database — never a plaintext fallback.
                    Log.e(TAG, "sync aborted: encrypted outbox unavailable (DI not started)")
                    return Result.failure()
                }
        val settingsRepo = koin?.get<SyncSettingsRepository>()
        val monitorRepo = koin?.get<SyncMonitorRepository>()
        val registry = koin?.get<SourceRegistry>()
        // M5 — one-shot alert engine for this run's connection; best-effort,
        // reuses the onSyncedItems hook so freshly pushed pages fire alerts
        // in the background too.
        val alertEngine = koin?.get<AlertEngineHost>()?.workerEngine(credential.integrationId)

        val client =
            runCatching {
                BridgeClients.create(
                    baseUrl = credential.baseUrl,
                    integrationId = credential.integrationId,
                    apiSecret = credential.apiSecret,
                    allowCleartext = credential.allowCleartext,
                )
            }.getOrNull() ?: return Result.success()
        val pipeline = HealthSyncPipeline(outbox, credential.integrationId)
        val stagedUploads = LargeDocumentFiles(EncryptedStagedFileStore(applicationContext))
        val revocation = koin?.get<AccessRevocationController>()
        val scopedSender =
            ConnectionScopedSender(
                credentialStore::loadAll,
                client,
                credential.integrationId,
                onAttention = { connectionId ->
                    revocation?.handleProbeFailure(connectionId, code = null, statusCode = 401)
                },
                onRevoked = { connectionId ->
                    revocation?.handleProbeFailure(connectionId, code = AccessRevocationController.REVOCATION_CODE, statusCode = 404)
                },
            )

        val settings = settingsRepo?.current()
        val sources = registry?.syncEnabled(settings ?: SyncSettings()).orEmpty()
        val nowMs = System.currentTimeMillis()
        // How far back the first sync reads (user-selectable; default 7 days).
        // A pending one-time history import overrides the window until the read
        // reaches the present. Aggregates walk one local day per window; record
        // backfill walks 30-day windows, both bounded by passes and minutes.
        val pendingHistoryImportFromMs = settings?.historyImportFromMs
        val backfillFloor =
            pendingHistoryImportFromMs
                ?: (settings?.historyWindow ?: SyncHistoryWindow.LAST_7_DAYS).floorEpochMs(nowMs)

        // Per-type tally + live progress, updated each batch.
        val perTypeSynced = mutableMapOf<HcType, Int>()
        val perTypeFailed = mutableMapOf<HcType, Int>()
        val coordinator =
            SyncCoordinator(
                outbox,
                BridgeSyncSender(client),
                SyncCoordinator.Config(
                    onSyncedItems = { items ->
                        items.forEach { tally(it, perTypeSynced) }
                        runCatching { alertEngine?.onSyncedItems(items) }
                    },
                    onDeadItems = { items -> items.forEach { tally(it, perTypeFailed) } },
                    onSyncOutcome = { outcome -> monitorRepo?.recordSyncOutcome(outcome) },
                    largeBody = stagedUploads::body,
                    onLargeItemSettled = { item, _ -> stagedUploads.delete(item) },
                    senderForItem = scopedSender::senderFor,
                ),
            )

        // 1. Read FIRST when the backlog is small — so the just-read items are
        //    drained in the SAME pass and the progress card reflects them (drain-
        //    then-read left the card stuck at "0 of 0" because the drain ran on
        //    an empty outbox before the read enqueued anything). Walk 1-day
        //    reading windows within this run until one yields data or the cursor
        //    catches up. HC reads are local, so walking empty days is fast.
        var readMore = false
        // A pending import completes only when Health Connect's cursor caught
        // up to now. A backlog-skipped or interrupted pass leaves it pending.
        var historyImportCaughtUp = true
        val initialPending = outbox.pendingCount()
        monitorRepo?.recordSyncResult(SOURCE_HC, emptyMap(), SyncStatus.Reading)
        val backgroundReadsGranted = backgroundReadPermissionGranted()
        val backgroundReadsRequired = BackgroundReadPermission.isSupported(Build.VERSION.SDK_INT)
        val canRead =
            BackgroundReadPolicy.decideSyncRead(
                isForeground = isAppForeground(),
                backgroundReadsEnabled = settings?.backgroundReadsEnabled == true,
                backgroundReadsGranted = backgroundReadsGranted,
                apiLevel = Build.VERSION.SDK_INT,
            )
        if (initialPending <= READ_RESUME_THRESHOLD) {
            if (canRead) {
                val readDeadline = System.currentTimeMillis() + READ_BUDGET_MS
                for (source in sources) {
                    val types = typesFor(source, settings)
                    if (types.isEmpty()) continue
                    try {
                        var caughtUp = false
                        while (!caughtUp && System.currentTimeMillis() < readDeadline) {
                            // Default ABSENT cursors to the backfill floor (not epoch) — otherwise
                            // the first sync / a reset scans from 1970 day-by-day and never reaches
                            // today's data within the read budget.
                            val stored = settingsRepo?.cursorStates?.first() ?: emptyMap()
                            val cursors =
                                types.associateWith { type ->
                                    stored[type] ?: HcCursorState.window(
                                        backfillFloor,
                                        untilMs = pendingHistoryImportFromMs?.let { nowMs },
                                    )
                                }
                            val windowStart = cursors.values.mapNotNull { it.windowMs }.minOrNull() ?: backfillFloor
                            val result = pipeline.readAndEnqueue(source, types, cursors)
                            if (result.health.isNotEmpty() && monitorRepo != null) {
                                monitorRepo.recordTypeHealth(source.id, result.health)
                            }
                            result.health.forEach { (type, health) ->
                                health.lastErrorClass?.let { error ->
                                    Log.w(TAG, "read ${source.id}: $type failed ($error)")
                                }
                            }
                            Log.i(TAG, "read ${source.id}: window from ${fmt(windowStart)} enqueued=${result.enqueued}")
                            monitorRepo?.reportReadingWindow("${fmt(windowStart)} → ${fmt(nowMs)}")
                            if (result.newCursors.isNotEmpty() && settingsRepo != null) {
                                settingsRepo.setCursorStates(result.newCursors)
                            }
                            if (result.latestByType.isNotEmpty() && monitorRepo != null) {
                                monitorRepo.reportLatestReadings(source.id, result.latestByType)
                            }
                            caughtUp = result.caughtUp.isEmpty() || result.caughtUp.all { it.value }
                            if (result.enqueued > 0) break // found data → drain it this run
                        }
                        if (!caughtUp) {
                            readMore = true
                            if (source.id == SOURCE_HC) historyImportCaughtUp = false
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "source ${source.id} read failed: ${e.javaClass.simpleName}: ${e.message}", e)
                        if (source.id == SOURCE_HC) historyImportCaughtUp = false
                        monitorRepo?.recordSyncResult(source.id, emptyMap(), SyncStatus.Error(e.message ?: e.javaClass.simpleName))
                    }
                }
            } else {
                // The user disabled background reads or the Android 15 permission
                // is missing: don't attempt a read the OS will reject per type.
                // Keep an in-flight history import pending until a readable pass.
                historyImportCaughtUp = false
                Log.i(TAG, "read skipped: background reads disabled or not granted")
            }
        } else {
            readMore = true // backlog still large — skip the read, just drain.
            historyImportCaughtUp = false
        }

        pendingHistoryImportFromMs
            ?.takeIf { historyImportCaughtUp && settings.healthConnectEnabled }
            ?.let { fromMs -> settingsRepo.completeHistoryImport(fromMs) }

        // 2. Drain the outbox (the backlog + anything the read just enqueued).
        val total = outbox.pendingCount()
        monitorRepo?.beginProgress(total)
        monitorRepo?.recordSyncResult(SOURCE_HC, emptyMap(), SyncStatus.Syncing)

        var synced = 0
        var deadLettered = 0
        var rateLimitedUntil: Long? = null
        val deadline = System.currentTimeMillis() + DRAIN_BUDGET_MS
        try {
            do {
                val drain = coordinator.drain()
                synced += drain.synced
                deadLettered += drain.deadLettered
                drain.rateLimitedUntil?.let { rateLimitedUntil = it }
                val remaining = outbox.pendingCount()
                monitorRepo?.reportProgress(
                    processed = synced + deadLettered,
                    total = total,
                    remaining = remaining,
                    perTypeSynced = perTypeSynced.toMap(),
                    perTypeFailed = perTypeFailed.toMap(),
                )
                // Rate-limited (429): further requests this window burn quota —
                // stop draining and chain a delayed continuation instead.
                if (rateLimitedUntil != null) break
                if (remaining == 0) break
                if (System.currentTimeMillis() >= deadline) break
            } while (true)
        } finally {
            Log.i(TAG, "drain pass: synced=$synced dead=$deadLettered remaining=${outbox.pendingCount()}")
        }

        // W2.2.3 — settle the local dose ledger from the outbox: a duplicate 200
        // clears the pending row (both are gone / dead-lettered here).
        runCatching { DoseActionService.fromContext(applicationContext)?.reconcile() }

        // 3. Report outcome. A skipped Health Connect read is not a success:
        //    the sync screen must tell the user why nothing new arrived.
        val status =
            when {
                deadLettered > 0 && synced == 0 -> SyncStatus.Error("$deadLettered dead-lettered")
                !canRead && sources.any { it.id == SOURCE_HC } ->
                    SyncStatus.BackgroundReadsSkipped(
                        permissionMissing = backgroundReadsRequired && !backgroundReadsGranted,
                    )
                else -> SyncStatus.Success(synced)
            }
        if (status is SyncStatus.Success) {
            // Stamps the family screen's "last successful sync" per connection.
            credentialStore.markSynced(credential.integrationId)
        }
        sources.forEach { source -> monitorRepo?.recordSyncResult(source.id, perTypeSynced, status) }
        monitorRepo?.endProgress(perTypeSynced.toMap(), perTypeFailed.toMap())
        monitorRepo?.reportReadingWindow(null)
        monitorRepo?.refresh()

        if (deadLettered > 0) {
            SyncNotifications.postDeadLetters(applicationContext, deadLettered)
        } else if (synced > 0) {
            SyncNotifications.postSyncSuccess(applicationContext, synced)
        }

        // 4. Reschedule while there's a backlog OR more history to backfill.
        //    APPEND_OR_REPLACE chains as a continuation — never cancels this pass.
        //    A 429 cooldown defers the chained pass past the rate-limit window.
        if (outbox.pendingCount() > 0 || readMore) {
            val delayMs = rateLimitedUntil?.let { (it - System.currentTimeMillis()).coerceAtLeast(0L) } ?: 0L
            SyncScheduler.syncContinue(applicationContext, delayMs)
        } else {
            monitorRepo?.clearProgress()
        }
        return Result.success()
    }

    /** Decode the item's `/sync` payload → record code → [HcType], tallying into [acc]. */
    private fun tally(
        item: OutboxItem,
        acc: MutableMap<HcType, Int>,
    ) {
        val type = SyncItems.recordCode(item)?.let(HcType::byCode) ?: return
        acc[type] = (acc[type] ?: 0) + 1
    }

    /** True when a started activity means Health Connect may be read in the foreground. */
    private fun isAppForeground(): Boolean =
        runCatching {
            ProcessLifecycleOwner
                .get()
                .lifecycle
                .currentState
                .isAtLeast(Lifecycle.State.STARTED)
        }.getOrDefault(false)

    /** The Android 15 background-read grant, or false when the provider cannot answer. */
    private suspend fun backgroundReadPermissionGranted(): Boolean =
        runCatching {
            HealthConnectClient
                .getOrCreate(applicationContext)
                .permissionController
                .getGrantedPermissions()
                .contains(HealthConnectPermissions.BACKGROUND_READ)
        }.getOrDefault(false)

    private fun typesFor(
        source: HealthDataSource,
        settings: SyncSettings?,
    ): Set<HcType> =
        if (source.id == "manual") {
            source.availableTypes.toSet()
        } else {
            settings?.enabledTypes ?: emptySet()
        }

    // Machine date key (ISO yyyy-MM-dd), not user copy — Locale.US is deliberate.
    private fun fmt(epochMs: Long): String = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(epochMs))

    private companion object {
        const val TAG = "HASyncWorker"
        const val SOURCE_HC = "health_connect"
        const val DRAIN_BUDGET_MS = 300_000L // 5 min — one pass drains heavily before chaining
        const val READ_BUDGET_MS = 15_000L // walk empty read windows for up to 15s within one pass
        const val READ_RESUME_THRESHOLD = 1_000 // don't read more while the backlog exceeds this

        /** Serializes periodic and on-demand passes in-process; the outbox
         *  claim is also one SQL transaction, so a row is claimed once. */
        val drainLock = Mutex()
    }
}

/**
 * The injected (SQLCipher-backed) outbox, or null when Koin is not started.
 * There is deliberately no plaintext fallback: the outbox carries patient data
 * and the app claims an encrypted store.
 */
internal fun resolveOutbox(koin: Koin?): OutboxStore? = koin?.getOrNull()
