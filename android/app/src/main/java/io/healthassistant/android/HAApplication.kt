package io.healthassistant.android

import android.app.Application
import android.os.StrictMode
import io.healthassistant.android.BuildConfig
import io.healthassistant.android.data.AccessRevocationController
import io.healthassistant.android.data.AppLockManager
import io.healthassistant.android.data.CredentialStore
import io.healthassistant.android.data.DatabaseMigrator
import io.healthassistant.android.data.OutboxConnectionBackfill
import io.healthassistant.android.data.PreferencesShareRevokeJournal
import io.healthassistant.android.data.STARTUP_FLUSH_TIMEOUT_MS
import io.healthassistant.android.data.StartupTrace
import io.healthassistant.android.data.cache.ObservationDatabase
import io.healthassistant.android.data.sweepPendingShareRevokes
import io.healthassistant.android.data.warmCache
import io.healthassistant.android.di.appModule
import io.healthassistant.android.notifications.NotificationChannels
import io.healthassistant.android.work.CapabilityHeartbeatScheduler
import io.healthassistant.android.work.MedicationReminderResync
import io.healthassistant.android.work.SyncScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.koin.android.ext.android.get
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin

/** Starts Koin on launch and schedules the periodic background sync (Phase 5). */
class HAApplication : Application() {
    /**
     * Phase B.4 — eagerly grabbed from Koin in [MainActivity] so the
     * ProcessLifecycleObserver can feed the backgrounded/foreground hooks
     * without doing its own Koin resolution in the lifecycle callback.
     * Resolved lazily after [startKoin] runs in [onCreate].
     */
    lateinit var appLockManager: AppLockManager
        private set

    override fun onCreate() {
        super.onCreate()
        System.loadLibrary("sqlcipher")
        // Phase L.2 — StrictMode in debug only. Network access on the main
        // thread crashes (always a bug → ANR risk); main-thread disk WRITES are
        // logged (catches the one-time Phase C migration + future regressions;
        // disk reads are intentionally not flagged — the app legitimately reads
        // DataStore/SharedPreferences on the main thread at startup). Stripped
        // from release by BuildConfig.DEBUG (R8 drops the dead branch).
        if (BuildConfig.DEBUG) {
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy
                    .Builder()
                    .detectDiskWrites()
                    .detectNetwork()
                    .penaltyLog()
                    .penaltyDeathOnNetwork()
                    .build(),
            )
            StrictMode.setVmPolicy(
                StrictMode.VmPolicy
                    .Builder()
                    .detectLeakedSqlLiteObjects()
                    .detectLeakedClosableObjects()
                    .penaltyLog()
                    .build(),
            )
        }
        startKoin {
            androidContext(this@HAApplication)
            modules(appModule)
        }
        val trace = get<StartupTrace>()
        trace.mark("onCreate")
        // A stalled cache must be visible: if first-content never arrives, flush
        // the breakdown at a bounded deadline. The flush is a no-op once
        // first-content has been emitted.
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            delay(STARTUP_FLUSH_TIMEOUT_MS)
            trace.flush("watchdog")
        }
        // Phase C — one-shot plaintext → SQLCipher migration. MUST run before
        // the encrypted Room DB is first opened (it deletes the old plaintext
        // cache file). runBlocking is fine: the DataStore guard makes it a
        // near-instant no-op after the first (upgrade) launch.
        runBlocking {
            DatabaseMigrator.migrateIfNeeded(this@HAApplication) {
                get<ObservationDatabase>().outboxDao()
            }
        }
        trace.mark("migrate")
        // The encrypted DB is opened here, on IO, the moment the plaintext→
        // SQLCipher migration allows it: the Keystore passphrase + SQLCipher
        // keying are the largest cold-start cost and must not wait for the
        // first Home query (nor run on main). Opening precedes no data: every
        // query still happens after this point and after the migration.
        warmOpenCache(trace)
        // A revoked connection is marked durably before its purge; re-run any
        // purge interrupted by a crash before any screen reads the cache. It
        // runs before the legacy-row stamp so a revoked connection can never
        // become the backfill target.
        runBlocking { get<AccessRevocationController>().sweepPending() }
        trace.mark("sweep")
        // Legacy outbox rows are stamped exactly once, at the v13 migration
        // boundary. The persisted flag means a later launch with a different
        // saved connection set can never retarget a row; unstamped rows keep
        // dead-lettering `connection_unknown`. Both the DAO and the credential
        // store are resolved only while the flag is unset.
        runBlocking {
            OutboxConnectionBackfill.runOnce(
                this@HAApplication,
                dao = { get<ObservationDatabase>().outboxDao() },
                connectionIds = { get<CredentialStore>().loadAll().map { it.integrationId } },
            )
        }
        trace.mark("stamp")
        appLockManager = get()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            sweepPendingShareRevokes(
                get<CredentialStore>().loadAll(),
                PreferencesShareRevokeJournal(this@HAApplication),
            )
        }
        runBlocking { SyncScheduler.schedulePeriodic(this@HAApplication) }
        SyncScheduler.schedulePullPeriodic(this)
        SyncScheduler.scheduleDocumentEvictor(this)
        SyncScheduler.scheduleWidgetRefresh(this)
        SyncScheduler.scheduleRevocationProbe(this)
        // W2.1 — re-derive the medication reminder schedule from the records
        // (cached when offline) so a dose tick survives a reboot/reschedule.
        MedicationReminderResync.request(this)
        // W2-exit — keep the server's app-binding fresh (daily) and report the
        // real toggle + zone on first start after an upgrade.
        CapabilityHeartbeatScheduler.schedule(this)
        CapabilityHeartbeatScheduler.requestIfStale(this)
        NotificationChannels.createAll(this)
        trace.mark("application")
    }

    /**
     * Warms the encrypted database on IO: resolving the Room singleton builds
     * the SQLCipher open-helper (Keystore passphrase), and opening it pays the
     * keying cost. Both are the largest cold-start cost on a mid-range device
     * and neither belongs on the main thread nor behind the first Home query.
     */
    private fun warmOpenCache(trace: StartupTrace) {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            warmCache({ get<ObservationDatabase>().openHelper.writableDatabase }, trace)
            trace.log()
        }
    }
}
