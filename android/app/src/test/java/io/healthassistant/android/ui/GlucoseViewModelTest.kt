package io.healthassistant.android.ui

import io.healthassistant.shared.analytics.CgmAnalyticsResult
import io.healthassistant.shared.analytics.CgmAnalyticsUnavailableReason
import io.healthassistant.shared.data.ObservationCode
import io.healthassistant.shared.data.ObservationPoint
import io.healthassistant.shared.data.cache.CacheMetaStore
import io.healthassistant.shared.data.cache.CacheRefreshMeta
import io.healthassistant.shared.data.cache.ObservationCache
import io.healthassistant.shared.data.repository.ConnectivityProvider
import io.healthassistant.shared.data.repository.ObservationGateway
import io.healthassistant.shared.data.repository.ObservationRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GlucoseViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val glucoseCode = "2339-0"

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeCache : ObservationCache {
        val rows = MutableStateFlow<List<ObservationPoint>>(emptyList())

        override suspend fun store(points: List<ObservationPoint>) {
            rows.value = (rows.value.associateBy { it.id } + points.associateBy { it.id }).values.toList()
        }

        override suspend fun storeSynced(
            points: List<ObservationPoint>,
            meta: CacheRefreshMeta,
        ) = store(points)

        override fun seriesFor(
            code: String,
            sinceMs: Long?,
            untilMs: Long?,
            limit: Int,
        ): Flow<List<ObservationPoint>> =
            rows.asStateFlow().map { list ->
                list
                    .filter { it.primaryCode == code }
                    .mapNotNull { p ->
                        val epoch =
                            p.effectiveDatetime?.let {
                                runCatching {
                                    java.time.Instant
                                        .parse(it)
                                        .toEpochMilli()
                                }.getOrNull()
                            }
                        epoch?.let { epoch to p }
                    }.filter { (epoch, _) ->
                        (sinceMs == null || epoch >= sinceMs) && (untilMs == null || epoch <= untilMs)
                    }.sortedBy { it.first }
                    .take(limit)
                    .map { it.second }
            }

        override fun latestPerBiomarker(limit: Int): Flow<List<ObservationPoint>> =
            rows.asStateFlow().map { list ->
                list
                    .groupBy { it.primaryCode }
                    .values
                    .map { g -> g.maxByOrNull { it.effectiveDatetime ?: "" }!! }
                    .take(limit)
            }

        override fun latestForCode(code: String): Flow<ObservationPoint?> =
            rows.asStateFlow().map { list -> list.filter { it.primaryCode == code }.maxByOrNull { it.effectiveDatetime ?: "" } }

        override fun previousForCode(code: String): Flow<ObservationPoint?> =
            rows.asStateFlow().map { list ->
                list
                    .filter { it.primaryCode == code }
                    .sortedByDescending { it.effectiveDatetime ?: "" }
                    .getOrNull(1)
            }

        override fun previousPerBiomarker(limit: Int): Flow<List<ObservationPoint>> =
            rows.asStateFlow().map { list ->
                list
                    .groupBy { it.primaryCode }
                    .values
                    .mapNotNull { group -> group.sortedByDescending { it.effectiveDatetime ?: "" }.getOrNull(1) }
                    .take(limit)
            }

        override suspend fun clearForCode(code: String) {
            rows.value = rows.value.filterNot { it.primaryCode == code }
        }

        override suspend fun clear() {
            rows.value = emptyList()
        }
    }

    private class FakeGateway : ObservationGateway {
        var fail = false
        var seriesCalls = 0

        override suspend fun latest(limit: Int): List<ObservationPoint> = emptyList()

        override suspend fun series(
            code: String,
            since: String,
            until: String,
            limit: Int,
        ): List<ObservationPoint> {
            seriesCalls += 1
            if (fail) error("offline")
            return emptyList()
        }
    }

    private fun point(id: String = "a") =
        ObservationPoint(
            id = id,
            effectiveDatetime = "2026-12-10T08:00:00Z",
            rawValue = 5.2,
            normalizedUnit = "mmol/L",
            code = ObservationCode(coding = listOf(ObservationCode.Coding(code = glucoseCode, system = "http://loinc.org"))),
        )

    private fun repo(
        cache: FakeCache,
        gateway: FakeGateway,
    ) = ObservationRepository(cache, gateway, ConnectivityProvider { true }, GlucoseNoopMetaStore)

    @Test
    fun `analytics loads alongside the raw curve`() =
        runTest(dispatcher) {
            val cache = FakeCache()
            cache.rows.value = listOf(point())
            val requested = mutableListOf<Int>()
            val vm =
                GlucoseViewModel(
                    repo = repo(cache, FakeGateway()),
                    glucoseCode = glucoseCode,
                    loadFailedMsg = "Couldn't load readings.",
                    analyticsFetcher = { days ->
                        requested.add(days)
                        CgmAnalyticsResult.Loaded(CgmTestFixtures.analytics(days = days))
                    },
                    analyticsErrorMessage = "Couldn't load CGM analytics.",
                )
            advanceUntilIdle()
            assertTrue(vm.state.value is GlucoseUiState.Loaded)
            val analytics = vm.analytics.value as CgmAnalyticsUiState.Loaded
            assertEquals(
                68.4,
                analytics.analytics.metrics!!
                    .timeInRange.percent,
                0.0,
            )
            assertEquals(14, vm.periodDays.value)
            assertEquals(listOf(14), requested)
        }

    @Test
    fun `unavailable old core keeps the raw curve and analytics stays silent`() =
        runTest(dispatcher) {
            val cache = FakeCache()
            cache.rows.value = listOf(point())
            val vm =
                GlucoseViewModel(
                    repo = repo(cache, FakeGateway()),
                    glucoseCode = glucoseCode,
                    loadFailedMsg = "Couldn't load readings.",
                    analyticsFetcher = { CgmAnalyticsResult.Unavailable(CgmAnalyticsUnavailableReason.NOT_FOUND) },
                    analyticsErrorMessage = "Couldn't load CGM analytics.",
                )
            advanceUntilIdle()
            assertTrue(vm.state.value is GlucoseUiState.Loaded)
            assertEquals(CgmAnalyticsUiState.Unavailable, vm.analytics.value)
        }

    @Test
    fun `malformed analytics is an error state and retry reloads`() =
        runTest(dispatcher) {
            val cache = FakeCache()
            cache.rows.value = listOf(point())
            var calls = 0
            val vm =
                GlucoseViewModel(
                    repo = repo(cache, FakeGateway()),
                    glucoseCode = glucoseCode,
                    loadFailedMsg = "Couldn't load readings.",
                    analyticsFetcher = {
                        calls += 1
                        if (calls == 1) {
                            CgmAnalyticsResult.Malformed(CgmAnalyticsUnavailableReason.MALFORMED)
                        } else {
                            CgmAnalyticsResult.Loaded(CgmTestFixtures.analytics())
                        }
                    },
                    analyticsErrorMessage = "Couldn't load CGM analytics.",
                )
            advanceUntilIdle()
            assertEquals(
                CgmAnalyticsUiState.Error("Couldn't load CGM analytics."),
                vm.analytics.value,
            )
            vm.retryAnalytics()
            advanceUntilIdle()
            assertTrue(vm.analytics.value is CgmAnalyticsUiState.Loaded)
            assertEquals(2, calls)
        }

    @Test
    fun `period selection refetches the analytics for the new period`() =
        runTest(dispatcher) {
            val cache = FakeCache()
            cache.rows.value = listOf(point())
            val requested = mutableListOf<Int>()
            val vm =
                GlucoseViewModel(
                    repo = repo(cache, FakeGateway()),
                    glucoseCode = glucoseCode,
                    loadFailedMsg = "Couldn't load readings.",
                    analyticsFetcher = { days ->
                        requested.add(days)
                        CgmAnalyticsResult.Loaded(CgmTestFixtures.analytics(days = days))
                    },
                    analyticsErrorMessage = "Couldn't load CGM analytics.",
                )
            advanceUntilIdle()
            vm.selectPeriod(30)
            advanceUntilIdle()
            assertEquals(listOf(14, 30), requested)
            assertEquals(30, vm.periodDays.value)
            assertEquals(
                30,
                (vm.analytics.value as CgmAnalyticsUiState.Loaded).analytics.window.days,
            )
            vm.selectPeriod(30)
            vm.selectPeriod(60)
            advanceUntilIdle()
            assertEquals(listOf(14, 30), requested)
        }

    @Test
    fun `stale analytics response after a period change is ignored`() =
        runTest(dispatcher) {
            val cache = FakeCache()
            cache.rows.value = listOf(point())
            val gates = mutableMapOf<Int, CompletableDeferred<CgmAnalyticsResult>>()
            val vm =
                GlucoseViewModel(
                    repo = repo(cache, FakeGateway()),
                    glucoseCode = glucoseCode,
                    loadFailedMsg = "Couldn't load readings.",
                    analyticsFetcher = { days ->
                        val gate = CompletableDeferred<CgmAnalyticsResult>()
                        gates[days] = gate
                        withContext(NonCancellable) { gate.await() }
                    },
                    analyticsErrorMessage = "Couldn't load CGM analytics.",
                )
            advanceUntilIdle()
            vm.selectPeriod(7)
            advanceUntilIdle()
            gates.getValue(7).complete(CgmAnalyticsResult.Loaded(CgmTestFixtures.analytics(days = 7)))
            advanceUntilIdle()
            assertEquals(7, (vm.analytics.value as CgmAnalyticsUiState.Loaded).analytics.window.days)
            gates.getValue(14).complete(CgmAnalyticsResult.Loaded(CgmTestFixtures.analytics(days = 14)))
            advanceUntilIdle()
            assertEquals(7, (vm.analytics.value as CgmAnalyticsUiState.Loaded).analytics.window.days)
            assertEquals(7, vm.periodDays.value)
        }

    @Test
    fun `raw observation error and retry behaviour is unchanged`() =
        runTest(dispatcher) {
            val cache = FakeCache()
            val gateway = FakeGateway().apply { fail = true }
            val vm =
                GlucoseViewModel(
                    repo = repo(cache, gateway),
                    glucoseCode = glucoseCode,
                    loadFailedMsg = "Couldn't load readings.",
                    analyticsFetcher = { CgmAnalyticsResult.Unavailable(CgmAnalyticsUnavailableReason.FEATURE_DISABLED) },
                    analyticsErrorMessage = "Couldn't load CGM analytics.",
                )
            advanceUntilIdle()
            assertEquals(GlucoseUiState.Error("Couldn't load readings."), vm.state.value)
            assertEquals(CgmAnalyticsUiState.Unavailable, vm.analytics.value)
            gateway.fail = false
            cache.rows.value = listOf(point())
            vm.retry()
            advanceUntilIdle()
            assertTrue(vm.state.value is GlucoseUiState.Loaded)
        }

    @Test
    fun `analytics loaded with no readings for the day leaves raw empty state`() =
        runTest(dispatcher) {
            val cache = FakeCache()
            val vm =
                GlucoseViewModel(
                    repo = repo(cache, FakeGateway()),
                    glucoseCode = glucoseCode,
                    loadFailedMsg = "Couldn't load readings.",
                    analyticsFetcher = { CgmAnalyticsResult.Loaded(CgmTestFixtures.analytics()) },
                    analyticsErrorMessage = "Couldn't load CGM analytics.",
                )
            advanceUntilIdle()
            assertEquals(GlucoseUiState.Empty(latestReading = false), vm.state.value)
            assertTrue(vm.analytics.value is CgmAnalyticsUiState.Loaded)
        }
}

private object GlucoseNoopMetaStore : CacheMetaStore {
    override suspend fun recordRefresh(meta: CacheRefreshMeta) = Unit

    override fun observe(domain: io.healthassistant.shared.data.cache.CacheDomain) =
        MutableStateFlow<io.healthassistant.shared.data.cache.CacheMetaState?>(null)

    override fun observeAll() = MutableStateFlow<List<io.healthassistant.shared.data.cache.CacheMetaState>>(emptyList())

    override suspend fun clearDomain(domain: io.healthassistant.shared.data.cache.CacheDomain) = Unit

    override suspend fun clear() = Unit
}
