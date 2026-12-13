package io.healthassistant.android.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.healthassistant.android.data.PullSyncRepository
import io.healthassistant.android.data.STARTUP_BUDGET_MS
import io.healthassistant.android.data.ServerReachability
import io.healthassistant.android.data.ServerReachabilityMonitor
import io.healthassistant.android.data.markFirstEmission
import io.healthassistant.android.data.markProcessPhase
import io.healthassistant.android.monitoring.SyncMonitor
import io.healthassistant.android.monitoring.SyncMonitorRepository
import io.healthassistant.android.settings.DashboardPrefsRepository
import io.healthassistant.bridge.Allergy
import io.healthassistant.bridge.BridgeClient
import io.healthassistant.bridge.Medication
import io.healthassistant.bridge.NotificationItem
import io.healthassistant.shared.bridge.BridgeThrottle
import io.healthassistant.shared.data.BiomarkerOption
import io.healthassistant.shared.data.BiomarkerOptions
import io.healthassistant.shared.data.BiomarkerReading
import io.healthassistant.shared.data.BiomarkerSummary
import io.healthassistant.shared.data.DashboardLayout
import io.healthassistant.shared.data.ExaminationSummary
import io.healthassistant.shared.data.HomeDashboardBuilder
import io.healthassistant.shared.data.HomeViewStyle
import io.healthassistant.shared.data.ObservationPoint
import io.healthassistant.shared.data.cache.CacheMapper
import io.healthassistant.shared.data.repository.BiomarkerCatalogRepository
import io.healthassistant.shared.data.repository.ClinicalRecordRepository
import io.healthassistant.shared.data.repository.ExaminationRepository
import io.healthassistant.shared.data.repository.NotificationRepository
import io.healthassistant.shared.data.repository.ObservationRepository
import io.healthassistant.shared.healthconnect.HcType
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Immutable UI state for the Home tab. The screen renders this directly; no
 * business logic in the composable. The `editOpen` flag lives here rather than
 * in `remember` so it survives process death.
 */
data class HomeUiState(
    val loading: Boolean = true,
    val rateLimited: Boolean = false,
    val monitor: SyncMonitor = SyncMonitor(),
    val readings: List<BiomarkerReading> = emptyList(),
    val options: List<BiomarkerOption> = emptyList(),
    val viewStyle: HomeViewStyle = HomeViewStyle.GRID,
    val shownCodes: Set<String> = DashboardLayout.basicCodes(),
    val order: List<String> = emptyList(),
    val editOpen: Boolean = false,
    val reachability: ServerReachability = ServerReachability.Online,
    // Phase H — active allergies for the Home safety card (H.3).
    val allergies: List<Allergy> = emptyList(),
    // Today merge — the daily check-in sections (meds / exams / inbox).
    val medications: List<Medication> = emptyList(),
    val recentExams: List<ExaminationSummary> = emptyList(),
    val inbox: List<NotificationItem> = emptyList(),
    val unreadCount: Int = 0,
)

/**
 * Owns the Home tab's data flow + state.
 *
 * **Offline-first (M1):** the dashboard cards now read from the on-device
 * observation cache via [ObservationRepository.observeLatest] — a Room-backed
 * reactive `Flow` that emits the merged local (Health Connect) + server
 * (bridge) newest-per-biomarker snapshot, instantly and offline. The network
 * refresh ([reload]) only *writes* into the cache; it never gates whether the
 * cards render. So going offline keeps the saved snapshot on screen instead of
 * clearing to empty. This is the fix for "syncing without displaying".
 *
 * **M2:** the biomarker catalog is cache-backed too ([BiomarkerCatalogRepository]
 * observe + refresh), so display names / units / reference ranges and the edit
 * dialog's option list survive an offline fresh launch. **M6:** the allergies
 * safety card reads from the clinical-record cache
 * ([ClinicalRecordRepository.observeAllergies]) — offline keeps the saved
 * allergies on screen instead of blanking the card.
 */
class HomeViewModel(
    private val client: BridgeClient,
    private val monitorRepo: SyncMonitorRepository,
    private val dashboardPrefs: DashboardPrefsRepository,
    private val repo: ObservationRepository,
    private val biomarkerRepo: BiomarkerCatalogRepository,
    private val recordRepo: ClinicalRecordRepository,
    private val examRepo: ExaminationRepository,
    private val notificationRepo: NotificationRepository,
    private val pullSync: PullSyncRepository,
    private val reachabilityMonitor: ServerReachabilityMonitor,
    private val throttle: BridgeThrottle,
) : ViewModel() {
    private val refreshKey = MutableStateFlow(0)
    private val rateLimited = MutableStateFlow(false)

    /** Optimistic layout override: set synchronously on a layout-pick so the
     *  UI updates with zero latency; [dashboardPrefs.viewStyle] stays the
     *  durable source (null = follow the stored preference). */
    private val viewStyleOverride = MutableStateFlow<HomeViewStyle?>(null)
    private val editOpen = MutableStateFlow(false)

    // The merged local + server snapshot, straight from the cache (reactive).
    // Each flow marks its subscription and first emission so the cold-start
    // breakdown can attribute the post-`db-open` interval to a query.
    private val cachedLatest: Flow<List<ObservationPoint>> =
        repo.observeLatest().markFirstEmission("cache-observations")

    // The cached biomarker catalog (reactive; swapped by refresh). Seeded with
    // "unknown" (null), not an empty list: the dashboard card mapping can then
    // keep a configured card as a skeleton instead of dropping it before the
    // catalog has emitted. `fromServer` falls back to the observation's own
    // display name until the catalog lands.
    private val cachedCatalog: Flow<List<BiomarkerSummary>?> =
        biomarkerRepo.observeAll().markFirstEmission("cache-catalog").withUnknown()

    // The cached allergies for the safety card (reactive).
    private val cachedAllergies: Flow<List<Allergy>> =
        recordRepo.observeAllergies().markFirstEmission("cache-allergies").withInitial(emptyList())

    // Today merge — the daily check-in sections (reactive, cache-backed).
    private val cachedMedications: Flow<List<Medication>> =
        recordRepo.observeMedications().markFirstEmission("cache-medications").withInitial(emptyList())
    private val cachedExams: Flow<List<ExaminationSummary>> =
        examRepo.observeAll().markFirstEmission("cache-exams").withInitial(emptyList())
    private val cachedInbox: Flow<Pair<List<NotificationItem>, Int>> =
        combine(notificationRepo.observeAll(), notificationRepo.observeUnreadCount()) { items, unread -> items to unread }
            .markFirstEmission("cache-inbox")
            .withInitial(emptyList<NotificationItem>() to 0)

    val state: StateFlow<HomeUiState> =
        combine(
            monitorRepo.monitor,
            combine(viewStyleOverride, dashboardPrefs.viewStyle.withInitial(HomeViewStyle.GRID)) { override, stored -> override ?: stored },
            dashboardPrefs.shownCodes.withInitial(DashboardLayout.basicCodes()),
            dashboardPrefs.order.withInitial(emptyList()),
            cachedLatest,
            cachedCatalog,
            cachedAllergies,
            cachedMedications,
            cachedExams,
            cachedInbox,
            editOpen,
            reachabilityMonitor.state,
            rateLimited,
        ) { values ->
            @Suppress("UNCHECKED_CAST")
            val monitor = values[0] as SyncMonitor
            val viewStyle = values[1] as HomeViewStyle
            val shownCodes = values[2] as Set<String>
            val order = values[3] as List<String>
            val cachedPoints = values[4] as List<ObservationPoint>
            val catalog = values[5] as List<BiomarkerSummary>?
            val allergies = values[6] as List<Allergy>
            val medications = values[7] as List<Medication>
            val exams = values[8] as List<ExaminationSummary>
            val inboxPair = values[9] as Pair<List<NotificationItem>, Int>
            val editing = values[10] as Boolean
            val reachability = values[11] as ServerReachability
            val limited = values[12] as Boolean

            val options = BiomarkerOptions.from(catalog.orEmpty(), cachedPoints)
            val merged = HomeDashboardBuilder.fromServer(cachedPoints, catalog.orEmpty())
            val shownReadings = homeReadings(shownCodes, merged, options, catalogKnown = catalog != null)
            HomeUiState(
                loading = false,
                rateLimited = limited,
                monitor = monitor,
                readings = DashboardLayout.filterAndOrder(shownReadings, emptySet(), order),
                options = options,
                viewStyle = viewStyle,
                shownCodes = shownCodes,
                order = order,
                editOpen = editing,
                reachability = reachability,
                allergies = allergies,
                medications = medications.filter { it.status?.uppercase() == "ACTIVE" },
                recentExams = exams.take(3),
                inbox = inboxPair.first.take(3),
                unreadCount = inboxPair.second,
            )
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue =
                HomeUiState(
                    loading = true,
                    reachability = reachabilityMonitor.state.value,
                ),
        )

    init {
        markProcessPhase("home-vm")
        // The startup measurement's last phase: the first cache read has
        // completed and Home can render real content.
        viewModelScope.launch {
            state.first { !it.loading }
            markProcessPhase("first-content")
        }
        // Initial load + every refreshKey bump (pull-to-refresh, "Sync now").
        // The first sync waits for the first cache emission: the local read must
        // win the SQLCipher connection pool, otherwise the network refresh's
        // writes compete with it and delay first content (the 1.9 s gap after
        // `db-open`). A stalled cache still lets the sync start after a bounded
        // wait, so a broken flow cannot suppress the refresh forever.
        viewModelScope.launch {
            var first = true
            refreshKey.collect {
                if (first) {
                    first = false
                    awaitFirstContent(state, INITIAL_SYNC_WAIT_MS)
                }
                reload()
            }
        }
        // Write local Health Connect samples into the cache (the merged source)
        // so observeLatest reflects on-device reads alongside server data.
        viewModelScope.launch {
            monitorRepo.monitor.collect { m ->
                val samples = m.latestReadings.values.map(CacheMapper::fromSample)
                if (samples.isNotEmpty()) runCatching { repo.storeLocal(samples) }
            }
        }
        // Phase G — re-fetch when the server reports clinical mutations (the
        // pull worker bumped the signal). `drop(1)` skips the initial replay so
        // a fresh launch doesn't trigger an extra fetch beyond the one above.
        viewModelScope.launch {
            pullSync.lastPullEpochMs.drop(1).collect { forceRefresh() }
        }
        // Reachability recovery — when the server becomes reachable again
        // (network returned OR the server came back), re-run the network
        // refresh that was skipped (the banner clears via the reactive
        // reachability flow in the state). `drop(1)` skips the initial replay;
        // a StateFlow re-emits only on transitions.
        viewModelScope.launch {
            reachabilityMonitor.state.drop(1).collect { r -> if (r == ServerReachability.Online) reload() }
        }
        // Rate-limit honesty: while the bridge's Retry-After window is open the
        // dashboard says it is retrying (never "no readings"); when it closes
        // the blocked reads are re-issued once.
        viewModelScope.launch {
            throttle.rateLimitedUntil.collect { until ->
                val waitMs = until - throttle.nowMillis()
                if (waitMs > 0L) {
                    rateLimited.value = true
                    delay(waitMs)
                    rateLimited.value = false
                    forceRefresh()
                } else {
                    rateLimited.value = false
                }
            }
        }
    }

    /** Refresh the dashboard caches from the bridge (observations latest,
     *  catalog, allergies, medications, exams, inbox — in parallel, per-source
     *  outcomes tolerated). Called on first load + "Sync now" +
     *  pull-to-refresh. When offline the network reads are skipped; the caches
     *  keep rendering the saved snapshot. */
    fun reload() {
        markProcessPhase("sync-start")
        // Re-probe on every user refresh so the banner updates promptly; skip
        // the network reads unless the server is actually reachable (a refresh
        // while unreachable would just time out against a dead host).
        reachabilityMonitor.checkNow()
        if (reachabilityMonitor.state.value != ServerReachability.Online) {
            markProcessPhase("sync-skipped")
            return
        }
        viewModelScope.launch {
            kotlinx.coroutines.coroutineScope {
                launch { runCatching { biomarkerRepo.refresh() } }
                launch { runCatching { recordRepo.refreshAllergies() } }
                launch { runCatching { recordRepo.refreshMedications() } }
                launch { runCatching { repo.refreshLatest() } }
                launch { runCatching { examRepo.refresh() } }
                launch { runCatching { notificationRepo.refresh(limit = 10) } }
            }
            markProcessPhase("sync-done")
        }
    }

    fun forceRefresh() {
        refreshKey.value++
    }

    fun openEdit() {
        editOpen.value = true
    }

    fun closeEdit() {
        editOpen.value = false
    }

    fun setViewStyle(style: HomeViewStyle) {
        viewStyleOverride.value = style
        viewModelScope.launch { dashboardPrefs.setViewStyle(style) }
    }

    fun toggleShown(
        code: String,
        shown: Boolean,
    ) {
        viewModelScope.launch {
            if (shown) dashboardPrefs.addCode(code) else dashboardPrefs.removeCode(code)
        }
    }

    fun moveCode(
        code: String,
        delta: Int,
    ) {
        viewModelScope.launch {
            // Re-derive the order from the current shown readings so a move
            // after the user has toggled cards reflects what's on screen.
            val current = state.value.readings.map { it.code }
            dashboardPrefs.setOrder(DashboardLayout.moveCode(current, code, delta))
        }
    }

    fun resetLayout() {
        viewModelScope.launch { dashboardPrefs.reset() }
    }

    companion object {
        /** Bound on the initial cache wait before the first sync is allowed to
         *  start anyway (a stalled flow must not suppress the refresh). The
         *  budget is the honest ceiling: if the local read cannot meet it, the
         *  launch is already reported over budget. */
        private const val INITIAL_SYNC_WAIT_MS = STARTUP_BUDGET_MS

        /** The factory the Route uses to construct this VM with the
         *  per-connection [BridgeClient] + Koin-resolved deps. */
        fun factory(
            client: BridgeClient,
            monitorRepo: SyncMonitorRepository,
            dashboardPrefs: DashboardPrefsRepository,
            repo: ObservationRepository,
            biomarkerRepo: BiomarkerCatalogRepository,
            recordRepo: ClinicalRecordRepository,
            examRepo: ExaminationRepository,
            notificationRepo: NotificationRepository,
            pullSync: PullSyncRepository,
            reachabilityMonitor: ServerReachabilityMonitor,
            throttle: BridgeThrottle,
        ) = viewModelFactory {
            initializer {
                HomeViewModel(
                    client,
                    monitorRepo,
                    dashboardPrefs,
                    repo,
                    biomarkerRepo,
                    recordRepo,
                    examRepo,
                    notificationRepo,
                    pullSync,
                    reachabilityMonitor,
                    throttle,
                )
            }
        }
    }
}

/**
 * Waits for the first non-loading Home state so the initial sync cannot race
 * the cache reads that produce it. Returns false when the bounded wait expires
 * (a stalled flow must not suppress the refresh forever).
 */
internal suspend fun awaitFirstContent(
    state: StateFlow<HomeUiState>,
    timeoutMs: Long,
): Boolean = withTimeoutOrNull(timeoutMs) { state.first { !it.loading } } != null

/**
 * Seeds a secondary flow with a cache-safe default so the Home `combine` can
 * emit from the database alone: a slow or sync-populated card cannot hold the
 * primary observations/catalog off the screen. The real cache value replaces it
 * immediately afterwards.
 */
private fun <T> Flow<T>.withInitial(value: T): Flow<T> = onStart { emit(value) }

/**
 * Seeds a flow with "unknown" (null) instead of an empty value: a card whose
 * source has not emitted yet must render its skeleton, not claim there is no
 * data. The first real emission replaces it.
 */
private fun <T> Flow<T>.withUnknown(): Flow<T?> =
    flow {
        emit(null)
        emitAll(this@withUnknown)
    }

/**
 * The dashboard cards for the user's layout. A configured code always yields a
 * card — the merged reading when there is one, the catalog placeholder when the
 * catalog knows the biomarker, else a placeholder named from the Health Connect
 * type. A card is never dropped because the catalog flow has not emitted;
 * [catalogKnown] false marks that placeholder [BiomarkerReading.pending] so the
 * card renders a skeleton instead of "no data yet".
 */
internal fun homeReadings(
    shownCodes: Set<String>,
    merged: List<BiomarkerReading>,
    options: List<BiomarkerOption>,
    catalogKnown: Boolean,
): List<BiomarkerReading> {
    val optionByCode = options.associateBy { it.code ?: it.id }
    return shownCodes.mapNotNull { code ->
        val existing = merged.firstOrNull { it.code == code }
        if (existing != null) return@mapNotNull existing
        val option = optionByCode[code]
        if (option != null) {
            return@mapNotNull BiomarkerReading(
                code = code,
                displayName = option.name,
                unit = option.unit,
                referenceRange = option.referenceRange,
                isTelemetry = option.isTelemetry,
            )
        }
        val hcType = HcType.byCode(code)
        BiomarkerReading(
            code = code,
            displayName = hcType?.display ?: code,
            hcType = hcType,
            pending = !catalogKnown,
        )
    }
}
