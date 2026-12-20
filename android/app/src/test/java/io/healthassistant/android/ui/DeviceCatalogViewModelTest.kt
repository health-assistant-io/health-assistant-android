package io.healthassistant.android.ui

import io.healthassistant.android.devices.CachedRemoteCatalog
import io.healthassistant.android.devices.CatalogRefreshOutcome
import io.healthassistant.android.devices.ContributorAppInfo
import io.healthassistant.android.devices.DeviceCatalogRepository
import io.healthassistant.android.devices.DeviceCatalogSource
import io.healthassistant.android.devices.DeviceHealthSnapshot
import io.healthassistant.android.devices.DeviceHealthSource
import io.healthassistant.android.settings.HealthConnectPermissions
import io.healthassistant.shared.devices.CatalogIntegrationOverlay
import io.healthassistant.shared.devices.CatalogUnavailableReason
import io.healthassistant.shared.devices.DEVICE_CATALOG_SCHEMA_VERSION
import io.healthassistant.shared.devices.Device
import io.healthassistant.shared.devices.DeviceAvailability
import io.healthassistant.shared.devices.DeviceCatalog
import io.healthassistant.shared.devices.DeviceCategory
import io.healthassistant.shared.devices.DevicePlatform
import io.healthassistant.shared.devices.DeviceRoute
import io.healthassistant.shared.devices.DeviceRouteKind
import io.healthassistant.shared.devices.DeviceRouteStatus
import io.healthassistant.shared.devices.RemoteCatalog
import io.healthassistant.shared.healthconnect.HcType
import io.healthassistant.shared.onboarding.ConnectionCredential
import io.healthassistant.shared.source.HcAvailability
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DeviceCatalogViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val heartRatePermission = HealthConnectPermissions.forType(HcType.HEART_RATE)

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `initial state loads the catalog then the Health Connect snapshot`() =
        runTest(dispatcher) {
            val gate = CompletableDeferred<DeviceHealthSnapshot>()
            val vm =
                DeviceCatalogViewModel(
                    catalogSource = FakeCatalogSource { catalog() },
                    healthSource = FakeHealthSource { gate.await() },
                    serverConnectAvailable = true,
                )
            assertTrue(vm.state.value.catalogLoading)
            assertTrue(vm.state.value.health is HealthConnectUiState.Loading)
            assertTrue(vm.state.value.serverConnectAvailable)
            assertTrue(!vm.state.value.serverConnectBlocked)

            advanceUntilIdle()
            assertEquals(
                "demo-watch",
                vm.state.value.catalog
                    ?.devices
                    ?.single()
                    ?.id,
            )
            assertTrue(vm.state.value.health is HealthConnectUiState.Loading)

            gate.complete(readySnapshot())
            advanceUntilIdle()
            val health = vm.state.value.health
            assertTrue(health is HealthConnectUiState.Ready)
            assertTrue((health as HealthConnectUiState.Ready).apps.isEmpty())
        }

    @Test
    fun `catalog error is isolated from the connected apps section`() =
        runTest(dispatcher) {
            val vm =
                DeviceCatalogViewModel(
                    catalogSource = FakeCatalogSource { error("broken catalog") },
                    healthSource = FakeHealthSource { readySnapshot() },
                )
            advanceUntilIdle()
            assertTrue(vm.state.value.catalogError)
            assertNull(vm.state.value.catalog)
            assertTrue(vm.state.value.health is HealthConnectUiState.Ready)
        }

    @Test
    fun `health source failure maps to an error state and retry reloads`() =
        runTest(dispatcher) {
            var calls = 0
            val vm =
                DeviceCatalogViewModel(
                    catalogSource = FakeCatalogSource { catalog() },
                    healthSource =
                        FakeHealthSource {
                            calls += 1
                            if (calls == 1) error("hc failed") else readySnapshot()
                        },
                )
            advanceUntilIdle()
            assertTrue(vm.state.value.health is HealthConnectUiState.Error)
            vm.retry()
            advanceUntilIdle()
            assertTrue(vm.state.value.health is HealthConnectUiState.Ready)
        }

    @Test
    fun `no provider and update required are distinct unavailable states`() =
        runTest(dispatcher) {
            val noProvider =
                DeviceCatalogViewModel(
                    catalogSource = FakeCatalogSource { catalog() },
                    healthSource = FakeHealthSource { DeviceHealthSnapshot(HcAvailability.NO_PROVIDER) },
                )
            advanceUntilIdle()
            assertEquals(HealthConnectUiState.Unavailable(updateRequired = false), noProvider.state.value.health)

            val update =
                DeviceCatalogViewModel(
                    catalogSource = FakeCatalogSource { catalog() },
                    healthSource = FakeHealthSource { DeviceHealthSnapshot(HcAvailability.UPDATE_REQUIRED) },
                )
            advanceUntilIdle()
            assertEquals(HealthConnectUiState.Unavailable(updateRequired = true), update.state.value.health)
        }

    @Test
    fun `permission missing shows the missing state and refresh after grant shows ready`() =
        runTest(dispatcher) {
            var snapshot = DeviceHealthSnapshot(availability = HcAvailability.PERMISSION_DENIED)
            val vm =
                DeviceCatalogViewModel(
                    catalogSource = FakeCatalogSource { catalog() },
                    healthSource = FakeHealthSource { snapshot },
                )
            advanceUntilIdle()
            val missing = vm.state.value.health as HealthConnectUiState.PermissionMissing
            assertEquals(0, missing.permissions.granted)
            assertTrue(missing.permissions.total > 0)
            assertEquals(
                HealthConnectPermissions.typeReadPermissions.size,
                missing.permissions.total,
            )

            snapshot = readySnapshot()
            vm.refreshHealth()
            advanceUntilIdle()
            assertTrue(vm.state.value.health is HealthConnectUiState.Ready)
        }

    @Test
    fun `ready state carries contributor apps with package fallback and permission flags`() =
        runTest(dispatcher) {
            val snapshot =
                DeviceHealthSnapshot(
                    availability = HcAvailability.AVAILABLE,
                    grantedPermissions =
                        setOf(
                            heartRatePermission,
                            HealthConnectPermissions.HISTORY,
                            HealthConnectPermissions.BACKGROUND_READ,
                        ),
                    backgroundReadsSupported = true,
                    contributors =
                        listOf(
                            ContributorAppInfo(
                                packageName = "com.acme.watch",
                                label = "",
                                recordTypes = listOf(HcType.HEART_RATE, HcType.STEPS),
                                lastSeenMs = 1_700_000_000_000L,
                            ),
                        ),
                )
            val vm =
                DeviceCatalogViewModel(
                    catalogSource = FakeCatalogSource { catalog() },
                    healthSource = FakeHealthSource { snapshot },
                )
            advanceUntilIdle()
            val ready = vm.state.value.health as HealthConnectUiState.Ready
            assertEquals(1, ready.permissions.granted)
            assertEquals(HealthConnectPermissions.typeReadPermissions.size, ready.permissions.total)
            assertTrue(ready.permissions.historyGranted)
            assertTrue(ready.permissions.backgroundSupported)
            assertTrue(ready.permissions.backgroundGranted)
            val app = ready.apps.single()
            assertEquals("com.acme.watch", app.label)
            assertEquals(listOf(HcType.HEART_RATE, HcType.STEPS), app.recordTypes)
            assertEquals(1_700_000_000_000L, app.lastSeenMs)
        }

    @Test
    fun `blocked server connect state is carried`() =
        runTest(dispatcher) {
            val vm =
                DeviceCatalogViewModel(
                    catalogSource = FakeCatalogSource { catalog() },
                    healthSource = FakeHealthSource { readySnapshot() },
                    serverConnectAvailable = false,
                    serverConnectBlocked = true,
                )
            advanceUntilIdle()
            assertTrue(vm.state.value.serverConnectBlocked)
            assertTrue(!vm.state.value.serverConnectAvailable)
        }

    @Test
    fun `search category and expanded device state are held by the view model`() =
        runTest(dispatcher) {
            val catalog =
                catalog(
                    device("demo-watch", DeviceCategory.WEARABLES),
                    device("demo-scale", DeviceCategory.SCALES_BODY),
                )
            val vm =
                DeviceCatalogViewModel(
                    catalogSource = FakeCatalogSource { catalog },
                    healthSource = FakeHealthSource { readySnapshot() },
                )
            advanceUntilIdle()
            vm.onQueryChange("scale")
            vm.onCategorySelected(DeviceCategory.SCALES_BODY)
            vm.onToggleDevice("demo-scale")
            assertEquals("scale", vm.state.value.query)
            assertEquals(DeviceCategory.SCALES_BODY, vm.state.value.category)
            assertEquals("demo-scale", vm.state.value.expandedDeviceId)
            vm.onToggleDevice("demo-scale")
            assertNull(vm.state.value.expandedDeviceId)
        }

    @Test
    fun `catalog with an unsupported schema version is treated as an error`() =
        runTest(dispatcher) {
            val vm =
                DeviceCatalogViewModel(
                    catalogSource = FakeCatalogSource { catalog().copy(schemaVersion = 0) },
                    healthSource = FakeHealthSource { readySnapshot() },
                )
            advanceUntilIdle()
            assertTrue(vm.state.value.catalogError)
            assertNull(vm.state.value.catalog)
        }

    @Test
    fun `bridge refresh overlays remote devices and integration state`() =
        runTest(dispatcher) {
            val repo = FakeCatalogRepository(refreshOutcome = CatalogRefreshOutcome.Updated(remote(), 500L))
            val vm =
                DeviceCatalogViewModel(
                    catalogSource = FakeCatalogSource { catalog() },
                    healthSource = FakeHealthSource { readySnapshot() },
                    catalogRepository = repo,
                    credential = credential(),
                )
            advanceUntilIdle()
            val state = vm.state.value
            assertEquals(
                "remote-watch",
                state.catalog
                    ?.devices
                    ?.single()
                    ?.id,
            )
            assertEquals(CatalogOrigin.REMOTE, state.catalogOrigin)
            assertEquals("2026-12-19.1", state.catalogVersion)
            assertTrue(state.catalogIntegrations.getValue("withings").installed)
            assertTrue(state.catalogIntegrations.getValue("withings").enabled)
            assertTrue(!state.catalogRefreshing)
            assertTrue(!state.catalogStale)
            assertTrue(!state.catalogError)
            assertEquals(credential(), repo.lastCredential)
        }

    @Test
    fun `old core flag off keeps the bundled catalog silently`() =
        runTest(dispatcher) {
            listOf(
                CatalogUnavailableReason.FEATURE_DISABLED,
                CatalogUnavailableReason.NOT_FOUND,
                CatalogUnavailableReason.VALIDATION,
            ).forEach { reason ->
                val repo = FakeCatalogRepository(refreshOutcome = CatalogRefreshOutcome.Unavailable(reason))
                val vm =
                    DeviceCatalogViewModel(
                        catalogSource = FakeCatalogSource { catalog() },
                        healthSource = FakeHealthSource { readySnapshot() },
                        catalogRepository = repo,
                        credential = credential(),
                    )
                advanceUntilIdle()
                val state = vm.state.value
                assertEquals(
                    "bundled catalog stays visible",
                    "demo-watch",
                    state.catalog
                        ?.devices
                        ?.single()
                        ?.id,
                )
                assertEquals(CatalogOrigin.BUNDLED, state.catalogOrigin)
                assertTrue(!state.catalogError)
                assertTrue(!state.catalogStale)
                assertTrue(!state.catalogRefreshing)
                assertTrue(state.catalogIntegrations.isEmpty())
            }
        }

    @Test
    fun `network failure keeps cached last-good and marks it stale`() =
        runTest(dispatcher) {
            val cached = CachedRemoteCatalog(remote(deviceId = "cached-watch"), "raw", 1_000L)
            val repo =
                FakeCatalogRepository(
                    cached = cached,
                    refreshOutcome = CatalogRefreshOutcome.Unavailable(CatalogUnavailableReason.NETWORK),
                )
            val vm =
                DeviceCatalogViewModel(
                    catalogSource = FakeCatalogSource { catalog() },
                    healthSource = FakeHealthSource { readySnapshot() },
                    catalogRepository = repo,
                    credential = credential(),
                )
            advanceUntilIdle()
            val state = vm.state.value
            assertEquals(
                "cached-watch",
                state.catalog
                    ?.devices
                    ?.single()
                    ?.id,
            )
            assertEquals(CatalogOrigin.CACHED, state.catalogOrigin)
            assertTrue(state.catalogStale)
            assertTrue(!state.catalogError)
            assertTrue(state.catalogIntegrations.getValue("withings").enabled)
        }

    @Test
    fun `refresh shows loading over cached data then applies success`() =
        runTest(dispatcher) {
            val gate = CompletableDeferred<CatalogRefreshOutcome>()
            val cached = CachedRemoteCatalog(remote(deviceId = "cached-watch"), "raw", 1_000L)
            val repo = FakeCatalogRepository(cached = cached, gate = gate)
            val vm =
                DeviceCatalogViewModel(
                    catalogSource = FakeCatalogSource { catalog() },
                    healthSource = FakeHealthSource { readySnapshot() },
                    catalogRepository = repo,
                    credential = credential(),
                )
            advanceUntilIdle()
            assertEquals(
                "cached-watch",
                vm.state.value.catalog
                    ?.devices
                    ?.single()
                    ?.id,
            )
            assertTrue(vm.state.value.catalogRefreshing)
            assertTrue("fresh cached overlay is not stale before refresh fails", !vm.state.value.catalogStale)
            assertEquals(1, repo.refreshCalls)

            gate.complete(CatalogRefreshOutcome.Updated(remote(deviceId = "fresh-watch", version = "2026-12-19.2"), 2_000L))
            advanceUntilIdle()
            val state = vm.state.value
            assertTrue(!state.catalogRefreshing)
            assertEquals(
                "fresh-watch",
                state.catalog
                    ?.devices
                    ?.single()
                    ?.id,
            )
            assertEquals(CatalogOrigin.REMOTE, state.catalogOrigin)
            assertEquals("2026-12-19.2", state.catalogVersion)
            assertTrue(!state.catalogStale)
        }

    @Test
    fun `manual refresh requests the catalog again and applies the newer answer`() =
        runTest(dispatcher) {
            val repo = FakeCatalogRepository(refreshOutcome = CatalogRefreshOutcome.Updated(remote(), 500L))
            val vm =
                DeviceCatalogViewModel(
                    catalogSource = FakeCatalogSource { catalog() },
                    healthSource = FakeHealthSource { readySnapshot() },
                    catalogRepository = repo,
                    credential = credential(),
                )
            advanceUntilIdle()
            repo.refreshOutcome = CatalogRefreshOutcome.Updated(remote(deviceId = "manual-watch", version = "2026-12-20.1"), 3_000L)

            vm.refreshCatalog()
            advanceUntilIdle()

            assertEquals(2, repo.refreshCalls)
            assertEquals(
                "manual-watch",
                vm.state.value.catalog
                    ?.devices
                    ?.single()
                    ?.id,
            )
            assertEquals("2026-12-20.1", vm.state.value.catalogVersion)
        }

    @Test
    fun `disconnected catalog hides refresh and never calls the repository`() =
        runTest(dispatcher) {
            val repo = FakeCatalogRepository(refreshOutcome = CatalogRefreshOutcome.Updated(remote(), 500L))
            val vm =
                DeviceCatalogViewModel(
                    catalogSource = FakeCatalogSource { catalog() },
                    healthSource = FakeHealthSource { readySnapshot() },
                    catalogRepository = repo,
                    credential = null,
                )
            advanceUntilIdle()
            assertTrue(!vm.state.value.catalogRefreshAvailable)
            assertEquals(0, repo.refreshCalls)
            assertEquals(CatalogOrigin.BUNDLED, vm.state.value.catalogOrigin)

            vm.refreshCatalog()
            advanceUntilIdle()
            assertEquals(0, repo.refreshCalls)
        }

    @Test
    fun `double tapping refresh starts only one in-flight request`() =
        runTest(dispatcher) {
            val gate = CompletableDeferred<CatalogRefreshOutcome>()
            val repo = FakeCatalogRepository(gate = gate)
            val vm =
                DeviceCatalogViewModel(
                    catalogSource = FakeCatalogSource { catalog() },
                    healthSource = FakeHealthSource { readySnapshot() },
                    catalogRepository = repo,
                    credential = credential(),
                )
            advanceUntilIdle()
            assertEquals(1, repo.refreshCalls)

            vm.refreshCatalog()
            vm.refreshCatalog()
            advanceUntilIdle()
            assertEquals("double tap must not amplify the refresh", 1, repo.refreshCalls)

            gate.complete(CatalogRefreshOutcome.Updated(remote(), 500L))
            advanceUntilIdle()
            assertTrue(!vm.state.value.catalogRefreshing)
            assertEquals(1, repo.refreshCalls)
        }

    @Test
    fun `retry while a refresh is in flight only retries health`() =
        runTest(dispatcher) {
            val gate = CompletableDeferred<CatalogRefreshOutcome>()
            val repo = FakeCatalogRepository(gate = gate)
            var healthCalls = 0
            val vm =
                DeviceCatalogViewModel(
                    catalogSource = FakeCatalogSource { catalog() },
                    healthSource =
                        FakeHealthSource {
                            healthCalls += 1
                            readySnapshot()
                        },
                    catalogRepository = repo,
                    credential = credential(),
                )
            advanceUntilIdle()
            assertEquals(1, repo.refreshCalls)
            assertEquals(1, healthCalls)

            vm.retry()
            advanceUntilIdle()
            assertEquals("retry must not start a second refresh", 1, repo.refreshCalls)
            assertEquals("health still retries", 2, healthCalls)
            assertTrue(vm.state.value.catalogRefreshing)

            gate.complete(CatalogRefreshOutcome.Updated(remote(), 500L))
            advanceUntilIdle()
            assertTrue(!vm.state.value.catalogRefreshing)
        }

    private fun credential(): ConnectionCredential = ConnectionCredential("https://server.example", "conn-1")

    private fun remote(
        deviceId: String = "remote-watch",
        version: String = "2026-12-19.1",
    ): RemoteCatalog =
        RemoteCatalog(
            schemaVersion = 1,
            catalogVersion = version,
            catalogEtag = "sha256:etag",
            generatedAt = "2026-12-19T00:00:00Z",
            devices = catalog(device(deviceId, DeviceCategory.BLOOD_PRESSURE)),
            integrations =
                mapOf(
                    "withings" to
                        CatalogIntegrationOverlay(
                            id = "withings",
                            installed = true,
                            enabled = true,
                            updateAvailable = false,
                            requiresCoreUpgrade = false,
                            incompatible = false,
                            revoked = false,
                        ),
                ),
            installed = emptyList(),
        )

    private fun readySnapshot(): DeviceHealthSnapshot =
        DeviceHealthSnapshot(
            availability = HcAvailability.AVAILABLE,
            grantedPermissions = setOf(heartRatePermission),
            backgroundReadsSupported = false,
        )

    private fun catalog(vararg devices: Device): DeviceCatalog =
        DeviceCatalog(
            schemaVersion = DEVICE_CATALOG_SCHEMA_VERSION,
            updated = "2026-12-19",
            devices = devices.toList(),
        )

    private fun catalog(): DeviceCatalog = catalog(device("demo-watch", DeviceCategory.WEARABLES))

    private fun device(
        id: String,
        category: DeviceCategory,
    ): Device =
        Device(
            id = id,
            vendor = "acme",
            model = id,
            category = category,
            availability = DeviceAvailability.AVAILABLE,
            routes =
                listOf(
                    DeviceRoute(
                        platform = DevicePlatform.ANDROID,
                        kind = DeviceRouteKind.HEALTH_CONNECT,
                        status = DeviceRouteStatus.VIA_RELAY,
                    ),
                ),
        )

    private class FakeCatalogSource(
        private val block: suspend () -> DeviceCatalog,
    ) : DeviceCatalogSource {
        override suspend fun load(): DeviceCatalog = block()
    }

    private class FakeHealthSource(
        private val block: suspend () -> DeviceHealthSnapshot,
    ) : DeviceHealthSource {
        override suspend fun load(): DeviceHealthSnapshot = block()
    }

    private class FakeCatalogRepository(
        private val cached: CachedRemoteCatalog? = null,
        var refreshOutcome: CatalogRefreshOutcome =
            CatalogRefreshOutcome.Unavailable(CatalogUnavailableReason.NOT_FOUND),
        private val gate: CompletableDeferred<CatalogRefreshOutcome>? = null,
    ) : DeviceCatalogRepository {
        var refreshCalls = 0
        var lastCredential: ConnectionCredential? = null

        override suspend fun loadCached(credential: ConnectionCredential?): CachedRemoteCatalog? = cached

        override suspend fun refresh(credential: ConnectionCredential?): CatalogRefreshOutcome {
            refreshCalls += 1
            lastCredential = credential
            return gate?.await() ?: refreshOutcome
        }

        override suspend fun clear(connectionId: String) = Unit

        override fun isStale(fetchedAtMs: Long): Boolean = false
    }
}
