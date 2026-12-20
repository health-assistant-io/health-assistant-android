package io.healthassistant.android.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import io.healthassistant.shared.devices.CatalogIntegrationOverlay
import io.healthassistant.shared.devices.CompanionApp
import io.healthassistant.shared.devices.Device
import io.healthassistant.shared.devices.DeviceAvailability
import io.healthassistant.shared.devices.DeviceCatalog
import io.healthassistant.shared.devices.DeviceCategory
import io.healthassistant.shared.devices.DevicePlatform
import io.healthassistant.shared.devices.DeviceRoute
import io.healthassistant.shared.devices.DeviceRouteKind
import io.healthassistant.shared.devices.DeviceRouteStatus
import io.healthassistant.shared.healthconnect.HcType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DeviceCatalogScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `loaded screen shows connected apps permission copy and device catalog`() {
        val state =
            baseState(
                health =
                    HealthConnectUiState.Ready(
                        permissions = permissions(historyGranted = false, backgroundSupported = false),
                        apps =
                            listOf(
                                ConnectedAppUi(
                                    packageName = "com.sec.android.app.shealth",
                                    label = "Samsung Health",
                                    icon = null,
                                    recordTypes = listOf(HcType.HEART_RATE, HcType.STEPS),
                                    lastSeenMs = 1_700_000_000_000L,
                                ),
                            ),
                    ),
            )
        setScreen(state)

        composeRule.onNodeWithText("Connected apps").assertExists()
        composeRule.onNodeWithText("Samsung Health").assertExists()
        composeRule.onNodeWithText("Heart Rate, Steps").assertExists()
        composeRule.onNodeWithText("1 of 20 record-type permissions allowed").assertExists()
        composeRule.onNodeWithText("History access: not allowed").assertExists()
        composeRule.onNodeWithText("Background reads: not needed on this Android version").assertExists()
        composeRule
            .onNodeWithText("Health Connect permissions are granted per record type for the whole app", substring = true)
            .assertExists()
        composeRule
            .onNodeWithText("Shows the newest 50 records per record type", substring = true)
            .assertExists()
        composeRule.onNodeWithText("Supported devices").assertExists()
        composeRule.onNodeWithText("Galaxy Demo Watch").assertExists()
        composeRule.onNodeWithText("IOS Only Model").assertDoesNotExist()
    }

    @Test
    fun `permission missing state explains and fires the permission action`() {
        var requested = false
        setScreen(
            baseState(
                health = HealthConnectUiState.PermissionMissing(permissions()),
            ),
            onRequestPermissions = { requested = true },
        )

        composeRule.onNodeWithText("Health Connect permission needed").assertExists()
        composeRule
            .onNodeWithText("Allow Health Assistant to read Health Connect", substring = true)
            .assertExists()
        composeRule.onNodeWithText("Review Health Connect permissions").performScrollTo().performClick()

        assertTrue(requested)
    }

    @Test
    fun `no contributors state explains the empty connected apps section`() {
        setScreen(
            baseState(
                health = HealthConnectUiState.Ready(permissions = permissions(), apps = emptyList()),
            ),
        )

        composeRule
            .onNodeWithText("No apps have written the Health Assistant record types in the last 30 days yet.")
            .assertExists()
    }

    @Test
    fun `unavailable states show distinct copy`() {
        setScreen(baseState(health = HealthConnectUiState.Unavailable(updateRequired = false)))
        composeRule.onNodeWithText("Health Connect isn't available on this phone.").assertExists()
    }

    @Test
    fun `update required state explains the update`() {
        setScreen(baseState(health = HealthConnectUiState.Unavailable(updateRequired = true)))
        composeRule.onNodeWithText("Update Health Connect to see connected apps.").assertExists()
    }

    @Test
    fun `health connect error state offers retry`() {
        var retried = false
        setScreen(
            baseState(health = HealthConnectUiState.Error(permissions())),
            onRetry = { retried = true },
        )
        composeRule.onNodeWithText("Couldn't check Health Connect right now.").assertExists()
        composeRule.onNodeWithText("Retry").performClick()
        assertTrue(retried)
    }

    @Test
    fun `tapping a device row fires the toggle callback`() {
        var toggled: String? = null
        setScreen(baseState(), onToggleDevice = { toggled = it })

        composeRule.onNodeWithText("Galaxy Demo Watch").performScrollTo().performClick()

        assertEquals("galaxy-demo", toggled)
    }

    @Test
    fun `device row exposes expansion state action label and chevron description`() {
        setScreen(baseState(expandedDeviceId = "galaxy-demo"))

        val node = composeRule.onNodeWithTag("device_row_galaxy-demo").fetchSemanticsNode()
        assertEquals("Expanded", node.config.getOrNull(SemanticsProperties.StateDescription))
        assertEquals("Hide details", node.config.getOrNull(SemanticsActions.OnClick)?.label)
        composeRule.onNodeWithContentDescription("Hide details").assertExists()
    }

    @Test
    fun `collapsed device row exposes collapsed semantics`() {
        setScreen(baseState())

        val node = composeRule.onNodeWithTag("device_row_galaxy-demo").fetchSemanticsNode()
        assertEquals("Collapsed", node.config.getOrNull(SemanticsProperties.StateDescription))
        assertEquals("Show details", node.config.getOrNull(SemanticsActions.OnClick)?.label)
    }

    @Test
    fun `health connect route shows setup steps and opens an allowed store link`() {
        var openedUrl: String? = null
        var openedPackage: String? = null
        setScreen(
            baseState(expandedDeviceId = "galaxy-demo"),
            onOpenStoreLink = { url, packageId ->
                openedUrl = url
                openedPackage = packageId
            },
        )

        composeRule
            .onNodeWithText("1. Install and open the companion app.", substring = true)
            .assertExists()
        composeRule.onNodeWithText("Works through Health Connect").assertExists()
        composeRule.onNodeWithText("internal QA note", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("Open companion app store page").performScrollTo().performClick()

        assertEquals("https://play.google.com/store/apps/details?id=com.acme.demo", openedUrl)
        assertEquals("com.acme.demo", openedPackage)
    }

    @Test
    fun `planned health connect route shows a notice instead of setup steps`() {
        setScreen(baseState(expandedDeviceId = "planned-hc"))

        composeRule
            .onNodeWithText("Coming soon — Health Connect relay support for this device is not verified yet.")
            .assertExists()
        composeRule
            .onNodeWithText("1. Install and open the companion app.", substring = true)
            .assertDoesNotExist()
    }

    @Test
    fun `disallowed companion store link stays text and has no open action`() {
        var opened = false
        setScreen(
            baseState(expandedDeviceId = "bad-link"),
            onOpenStoreLink = { _, _ -> opened = true },
        )

        composeRule
            .onNodeWithText("Store link can't be opened automatically", substring = true)
            .assertExists()
        composeRule.onNodeWithText("https://evil.example/app").assertExists()
        composeRule.onNodeWithText("Open companion app store page").assertDoesNotExist()
        assertTrue(!opened)
    }

    @Test
    fun `cloud supported route opens the server integrations action`() {
        var openedServer = false
        setScreen(
            baseState(expandedDeviceId = "cloud-supported"),
            onOpenServer = { openedServer = true },
        )

        composeRule
            .onNodeWithText("Your server's connector can bring this device's data in.")
            .assertExists()
        composeRule.onNodeWithText("Connect on your server").performScrollTo().performClick()
        assertTrue(openedServer)
    }

    @Test
    fun `cloud route without a connection explains instead of a dead button`() {
        setScreen(
            baseState(expandedDeviceId = "cloud-supported", serverConnectAvailable = false),
            onOpenServer = null,
        )

        composeRule
            .onNodeWithText("Connect the app to your server to set up this integration.")
            .assertExists()
        composeRule.onNodeWithText("Connect on your server").assertDoesNotExist()
    }

    @Test
    fun `cloud route with an unverifiable server origin explains instead of launching`() {
        setScreen(
            baseState(
                expandedDeviceId = "cloud-supported",
                serverConnectAvailable = false,
                serverConnectBlocked = true,
            ),
            onOpenServer = null,
        )

        composeRule
            .onNodeWithText("Couldn't verify your server's web address", substring = true)
            .assertExists()
        composeRule.onNodeWithText("Connect on your server").assertDoesNotExist()
    }

    @Test
    fun `cloud planned route is honest and still offers the server page`() {
        setScreen(baseState(expandedDeviceId = "cloud-planned"))

        composeRule
            .onNodeWithText("Coming soon — this cloud connector is not available yet.")
            .assertExists()
        composeRule.onNodeWithText("Connect on your server").assertExists()
    }

    @Test
    fun `cloud no public api route explains with no connect action`() {
        setScreen(baseState(expandedDeviceId = "cloud-no-api"))

        composeRule
            .onNodeWithText("No public patient API", substring = true)
            .assertExists()
        composeRule.onNodeWithText("Connect on your server").assertDoesNotExist()
    }

    @Test
    fun `gadgetbridge route shows its relay explanation`() {
        setScreen(baseState(expandedDeviceId = "gadget"))
        composeRule.onNodeWithText("Gadgetbridge relay").assertExists()
        composeRule.onNodeWithText("Gadgetbridge can relay supported models", substring = true).assertExists()
    }

    @Test
    fun `ios only devices are omitted and an unmatched search explains`() {
        setScreen(baseState(query = "zzz"))
        composeRule.onNodeWithText("No devices match your search.").assertExists()
        composeRule.onNodeWithText("IOS Only Model").assertDoesNotExist()
    }

    @Test
    fun `search field and category chips fire their callbacks`() {
        var query = ""
        var category: DeviceCategory? = null
        setScreen(
            baseState(query = "zzz"),
            onQueryChange = { query = it },
            onCategorySelected = { category = it },
        )

        composeRule.onNodeWithTag("devices_search").performTextReplacement("oura")
        composeRule.onNodeWithText("Wearables").performClick()

        assertEquals("oura", query)
        assertEquals(DeviceCategory.WEARABLES, category)
    }

    @Test
    fun `catalog error state offers retry`() {
        var retried = false
        setScreen(
            baseState(catalog = null, catalogError = true, catalogLoading = false),
            onRetry = { retried = true },
        )
        composeRule.onNodeWithText("Couldn't load the device list.").assertExists()
        composeRule.onNodeWithText("Retry").performClick()
        assertTrue(retried)
    }

    @Test
    fun `refresh action is labelled and fires the callback`() {
        var refreshed = false
        setScreen(baseState(catalogRefreshAvailable = true), onRefreshCatalog = { refreshed = true })

        composeRule.onNodeWithContentDescription("Refresh device list").performClick()

        assertTrue(refreshed)
    }

    @Test
    fun `refresh action is hidden when not connected`() {
        setScreen(baseState(catalogRefreshAvailable = false))

        composeRule.onNodeWithContentDescription("Refresh device list").assertDoesNotExist()
    }

    @Test
    fun `refreshing and stale states are shown truthfully`() {
        setScreen(baseState(catalogRefreshing = true, catalogStale = true))

        composeRule.onNodeWithText("Updating device list…").assertExists()
        composeRule
            .onNodeWithText("Showing the saved device list — couldn't refresh from your server.")
            .assertExists()
    }

    @Test
    fun `cloud route shows connected and disabled integration states from the overlay`() {
        setScreen(
            baseState(
                expandedDeviceId = "cloud-supported",
                catalogIntegrations = mapOf("withings" to overlay(installed = true, enabled = true)),
            ),
        )
        composeRule.onNodeWithText("Connected on your server").assertExists()
    }

    @Test
    fun `cloud route reflects an installed disabled integration`() {
        setScreen(
            baseState(
                expandedDeviceId = "cloud-supported",
                catalogIntegrations = mapOf("withings" to overlay(installed = true, enabled = false)),
            ),
        )
        composeRule.onNodeWithText("Installed on your server, disabled").assertExists()
    }

    @Test
    fun `cloud route reflects incompatible and revoked integrations`() {
        setScreen(
            baseState(
                expandedDeviceId = "cloud-supported",
                catalogIntegrations = mapOf("withings" to overlay(incompatible = true)),
            ),
        )
        composeRule.onNodeWithText("This integration is incompatible with your server version.").assertExists()
        composeRule.onNodeWithText("Connect on your server").assertDoesNotExist()
    }

    @Test
    fun `cloud route reflects a revoked integration`() {
        setScreen(
            baseState(
                expandedDeviceId = "cloud-supported",
                catalogIntegrations = mapOf("withings" to overlay(revoked = true)),
            ),
        )
        composeRule.onNodeWithText("This integration has been revoked on your server.").assertExists()
        composeRule.onNodeWithText("Connect on your server").assertDoesNotExist()
    }

    @Test
    fun `T1 update notice appears only when update and core upgrade flags are present`() {
        setScreen(
            baseState(
                expandedDeviceId = "cloud-supported",
                catalogIntegrations =
                    mapOf("withings" to overlay(updateAvailable = true, requiresCoreUpgrade = true)),
            ),
        )
        composeRule
            .onNodeWithText("A newer version is available — it requires a server upgrade.")
            .assertExists()
    }

    private fun setScreen(
        state: DeviceCatalogUiState,
        onRetry: () -> Unit = {},
        onRefreshCatalog: () -> Unit = {},
        onQueryChange: (String) -> Unit = {},
        onCategorySelected: (DeviceCategory?) -> Unit = {},
        onToggleDevice: (String) -> Unit = {},
        onRequestPermissions: () -> Unit = {},
        onOpenServer: (() -> Unit)? = {},
        onOpenStoreLink: (url: String, packageId: String) -> Unit = { _, _ -> },
    ) {
        composeRule.setContent {
            DeviceCatalogScreen(
                state = state,
                onBack = {},
                onRetry = onRetry,
                onRefreshCatalog = onRefreshCatalog,
                onQueryChange = onQueryChange,
                onCategorySelected = onCategorySelected,
                onToggleDevice = onToggleDevice,
                onRequestPermissions = onRequestPermissions,
                onOpenServer = onOpenServer,
                onOpenStoreLink = onOpenStoreLink,
            )
        }
    }

    private fun baseState(
        health: HealthConnectUiState = HealthConnectUiState.Ready(permissions(), emptyList()),
        catalog: DeviceCatalog? = fixtureCatalog(),
        catalogLoading: Boolean = false,
        catalogError: Boolean = false,
        query: String = "",
        category: DeviceCategory? = null,
        expandedDeviceId: String? = null,
        serverConnectAvailable: Boolean = true,
        serverConnectBlocked: Boolean = false,
        catalogRefreshAvailable: Boolean = false,
        catalogRefreshing: Boolean = false,
        catalogStale: Boolean = false,
        catalogIntegrations: Map<String, CatalogIntegrationOverlay> = emptyMap(),
    ): DeviceCatalogUiState =
        DeviceCatalogUiState(
            catalog = catalog,
            catalogLoading = catalogLoading,
            catalogError = catalogError,
            query = query,
            category = category,
            expandedDeviceId = expandedDeviceId,
            health = health,
            serverConnectAvailable = serverConnectAvailable,
            serverConnectBlocked = serverConnectBlocked,
            catalogRefreshAvailable = catalogRefreshAvailable,
            catalogRefreshing = catalogRefreshing,
            catalogStale = catalogStale,
            catalogIntegrations = catalogIntegrations,
        )

    private fun overlay(
        installed: Boolean = true,
        enabled: Boolean = true,
        updateAvailable: Boolean = false,
        requiresCoreUpgrade: Boolean = false,
        incompatible: Boolean = false,
        revoked: Boolean = false,
    ): CatalogIntegrationOverlay =
        CatalogIntegrationOverlay(
            id = "withings",
            installed = installed,
            enabled = enabled,
            updateAvailable = updateAvailable,
            requiresCoreUpgrade = requiresCoreUpgrade,
            incompatible = incompatible,
            revoked = revoked,
        )

    private fun permissions(
        historyGranted: Boolean = true,
        backgroundSupported: Boolean = true,
        backgroundGranted: Boolean = false,
    ): HealthPermissionsUi =
        HealthPermissionsUi(
            granted = 1,
            total = 20,
            historyGranted = historyGranted,
            backgroundSupported = backgroundSupported,
            backgroundGranted = backgroundGranted,
        )

    private fun fixtureCatalog(): DeviceCatalog =
        DeviceCatalog(
            schemaVersion = 1,
            updated = "2026-12-19",
            devices =
                listOf(
                    device(
                        id = "galaxy-demo",
                        model = "Galaxy Demo Watch",
                        category = DeviceCategory.WEARABLES,
                        routes =
                            listOf(
                                DeviceRoute(
                                    platform = DevicePlatform.ANDROID,
                                    kind = DeviceRouteKind.HEALTH_CONNECT,
                                    status = DeviceRouteStatus.VIA_RELAY,
                                ),
                            ),
                        companion =
                            CompanionApp(
                                platform = DevicePlatform.ANDROID,
                                packageId = "com.acme.demo",
                                storeUrl = "https://play.google.com/store/apps/details?id=com.acme.demo",
                            ),
                    ),
                    device(
                        id = "planned-hc",
                        model = "Planned Relay Watch",
                        category = DeviceCategory.WEARABLES,
                        routes =
                            listOf(
                                DeviceRoute(
                                    platform = DevicePlatform.ANDROID,
                                    kind = DeviceRouteKind.HEALTH_CONNECT,
                                    status = DeviceRouteStatus.PLANNED,
                                ),
                            ),
                    ),
                    device(
                        id = "bad-link",
                        model = "Bad Link Band",
                        category = DeviceCategory.WEARABLES,
                        routes =
                            listOf(
                                DeviceRoute(
                                    platform = DevicePlatform.ANDROID,
                                    kind = DeviceRouteKind.HEALTH_CONNECT,
                                    status = DeviceRouteStatus.VIA_RELAY,
                                ),
                            ),
                        companion =
                            CompanionApp(
                                platform = DevicePlatform.ANDROID,
                                packageId = "com.acme.bad",
                                storeUrl = "https://evil.example/app",
                            ),
                    ),
                    device(
                        id = "cloud-supported",
                        model = "Cloud BP Cuff",
                        category = DeviceCategory.BLOOD_PRESSURE,
                        routes =
                            listOf(
                                DeviceRoute(
                                    platform = DevicePlatform.ANDROID,
                                    kind = DeviceRouteKind.CLOUD,
                                    status = DeviceRouteStatus.SUPPORTED,
                                    integrationId = "withings",
                                ),
                            ),
                    ),
                    device(
                        id = "cloud-planned",
                        model = "Planned CGM",
                        category = DeviceCategory.CGM_GLUCOSE,
                        routes =
                            listOf(
                                DeviceRoute(
                                    platform = DevicePlatform.ANDROID,
                                    kind = DeviceRouteKind.CLOUD,
                                    status = DeviceRouteStatus.PLANNED,
                                    integrationId = "dexcom",
                                ),
                            ),
                    ),
                    device(
                        id = "cloud-no-api",
                        model = "No API Oximeter",
                        category = DeviceCategory.OXIMETRY_THERMOMETRY,
                        routes =
                            listOf(
                                DeviceRoute(
                                    platform = DevicePlatform.ANDROID,
                                    kind = DeviceRouteKind.CLOUD,
                                    status = DeviceRouteStatus.NO_PUBLIC_API,
                                ),
                            ),
                    ),
                    device(
                        id = "gadget",
                        model = "Gadget Band",
                        category = DeviceCategory.RINGS_BANDS,
                        routes =
                            listOf(
                                DeviceRoute(
                                    platform = DevicePlatform.ANDROID,
                                    kind = DeviceRouteKind.GADGETBRIDGE,
                                    status = DeviceRouteStatus.PLANNED,
                                ),
                            ),
                    ),
                    device(
                        id = "ios-only",
                        model = "IOS Only Model",
                        category = DeviceCategory.WEARABLES,
                        routes =
                            listOf(
                                DeviceRoute(
                                    platform = DevicePlatform.IOS,
                                    kind = DeviceRouteKind.HEALTHKIT,
                                    status = DeviceRouteStatus.PLANNED,
                                ),
                            ),
                    ),
                ),
        )

    private fun device(
        id: String,
        model: String,
        category: DeviceCategory,
        routes: List<DeviceRoute>,
        companion: CompanionApp? = null,
    ): Device =
        Device(
            id = id,
            vendor = "acme",
            model = model,
            category = category,
            availability = DeviceAvailability.AVAILABLE,
            routes = routes,
            companionApps = companion?.let { mapOf(it.platform to it) }.orEmpty(),
            notes = "Verify before shipping — internal QA note.",
        )
}
