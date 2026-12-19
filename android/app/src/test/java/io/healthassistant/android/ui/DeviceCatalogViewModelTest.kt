package io.healthassistant.android.ui

import io.healthassistant.android.devices.ContributorAppInfo
import io.healthassistant.android.devices.DeviceCatalogSource
import io.healthassistant.android.devices.DeviceHealthSnapshot
import io.healthassistant.android.devices.DeviceHealthSource
import io.healthassistant.android.settings.HealthConnectPermissions
import io.healthassistant.shared.devices.DEVICE_CATALOG_SCHEMA_VERSION
import io.healthassistant.shared.devices.Device
import io.healthassistant.shared.devices.DeviceAvailability
import io.healthassistant.shared.devices.DeviceCatalog
import io.healthassistant.shared.devices.DeviceCategory
import io.healthassistant.shared.devices.DevicePlatform
import io.healthassistant.shared.devices.DeviceRoute
import io.healthassistant.shared.devices.DeviceRouteKind
import io.healthassistant.shared.devices.DeviceRouteStatus
import io.healthassistant.shared.healthconnect.HcType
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
}
