package io.healthassistant.android.devices

import io.healthassistant.shared.devices.CompanionApp
import io.healthassistant.shared.devices.Device
import io.healthassistant.shared.devices.DeviceAvailability
import io.healthassistant.shared.devices.DeviceCatalog
import io.healthassistant.shared.devices.DeviceCategory
import io.healthassistant.shared.devices.DevicePlatform
import io.healthassistant.shared.devices.DeviceRoute
import io.healthassistant.shared.devices.DeviceRouteKind
import io.healthassistant.shared.devices.DeviceRouteStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceCatalogLinksTest {
    @Test
    fun `play store link is allowed only for its declared package over https`() {
        val ok =
            isAllowedCompanionStoreUrl(
                "https://play.google.com/store/apps/details?id=com.withings.wiscale2",
                DevicePlatform.ANDROID,
                "com.withings.wiscale2",
            )
        assertTrue(ok)
        assertFalse(
            isAllowedCompanionStoreUrl(
                "https://play.google.com/store/apps/details?id=com.withings.wiscale2&hl=en",
                DevicePlatform.ANDROID,
                "com.withings.wiscale2",
            ),
        )
        assertFalse(
            isAllowedCompanionStoreUrl(
                "https://play.google.com/store/apps/details?id=com.withings.wiscale2&id=com.withings.wiscale2",
                DevicePlatform.ANDROID,
                "com.withings.wiscale2",
            ),
        )
        assertFalse(
            isAllowedCompanionStoreUrl(
                "https://play.google.com/store/apps/details/?id=com.withings.wiscale2",
                DevicePlatform.ANDROID,
                "com.withings.wiscale2",
            ),
        )
        assertFalse(
            isAllowedCompanionStoreUrl(
                "https://play.google.com/apps/details?id=com.withings.wiscale2",
                DevicePlatform.ANDROID,
                "com.withings.wiscale2",
            ),
        )
        assertFalse(
            isAllowedCompanionStoreUrl(
                "https://play.google.com/store/apps/details?id=com.withings.wiscale2#frag",
                DevicePlatform.ANDROID,
                "com.withings.wiscale2",
            ),
        )
        assertFalse(
            isAllowedCompanionStoreUrl(
                "https://play.google.com/store/apps/details?id=com.withings.wiscale2#",
                DevicePlatform.ANDROID,
                "com.withings.wiscale2",
            ),
        )
        assertFalse(
            isAllowedCompanionStoreUrl(
                "https://play.google.com/store/apps/details?id=com.other.app",
                DevicePlatform.ANDROID,
                "com.withings.wiscale2",
            ),
        )
        assertFalse(
            isAllowedCompanionStoreUrl(
                "http://play.google.com/store/apps/details?id=com.withings.wiscale2",
                DevicePlatform.ANDROID,
                "com.withings.wiscale2",
            ),
        )
        assertFalse(
            isAllowedCompanionStoreUrl(
                "https://user@play.google.com/store/apps/details?id=com.withings.wiscale2",
                DevicePlatform.ANDROID,
                "com.withings.wiscale2",
            ),
        )
        assertFalse(
            isAllowedCompanionStoreUrl(
                "https://play.google.com:8443/store/apps/details?id=com.withings.wiscale2",
                DevicePlatform.ANDROID,
                "com.withings.wiscale2",
            ),
        )
    }

    @Test
    fun `apple store link requires the app id path shape`() {
        assertTrue(
            isAllowedCompanionStoreUrl(
                "https://apps.apple.com/app/id1234567890",
                DevicePlatform.IOS,
                "com.acme.demo",
            ),
        )
        assertTrue(
            isAllowedCompanionStoreUrl(
                "https://apps.apple.com/us/app/id1234567890/",
                DevicePlatform.IOS,
                "com.acme.demo",
            ),
        )
        assertFalse(
            isAllowedCompanionStoreUrl(
                "https://apps.apple.com/app/idabc",
                DevicePlatform.IOS,
                "com.acme.demo",
            ),
        )
        assertFalse(
            isAllowedCompanionStoreUrl(
                "https://apps.apple.com/foo/id1234567890",
                DevicePlatform.IOS,
                "com.acme.demo",
            ),
        )
        assertFalse(
            isAllowedCompanionStoreUrl(
                "https://apps.apple.com/app/id1234567890?l=en",
                DevicePlatform.IOS,
                "com.acme.demo",
            ),
        )
        assertFalse(
            isAllowedCompanionStoreUrl(
                "https://apps.apple.com/app/id1234567890#frag",
                DevicePlatform.IOS,
                "com.acme.demo",
            ),
        )
        assertFalse(
            isAllowedCompanionStoreUrl(
                "https://user@apps.apple.com/app/id1234567890",
                DevicePlatform.IOS,
                "com.acme.demo",
            ),
        )
        assertFalse(
            isAllowedCompanionStoreUrl(
                "http://apps.apple.com/app/id1234567890",
                DevicePlatform.IOS,
                "com.acme.demo",
            ),
        )
    }

    @Test
    fun `non-allowlisted hosts and cross-platform store hosts are refused`() {
        assertFalse(isAllowedStore("https://evil.example/app?packageId=com.acme.demo"))
        assertFalse(isAllowedStore("https://apps.apple.com/app/id123456789"))
        assertFalse(isAllowedStore("https://apps.samsung.com/appstore/app.do?appId=com.acme.demo"))
        assertFalse(isAllowedStore("https://appgallery.huawei.com/app/C100000"))
        assertFalse(
            isAllowedCompanionStoreUrl(
                "https://play.google.com/store/apps/details?id=com.acme.demo",
                DevicePlatform.IOS,
                "com.acme.demo",
            ),
        )
        assertTrue(
            isAllowedCompanionStoreUrl(
                "https://apps.apple.com/app/id123456789",
                DevicePlatform.IOS,
                "com.acme.demo",
            ),
        )
    }

    @Test
    fun `allowed companion store url returns null for a refused link`() {
        val allowed =
            CompanionApp(
                platform = DevicePlatform.ANDROID,
                packageId = "com.acme.demo",
                storeUrl = "https://play.google.com/store/apps/details?id=com.acme.demo",
            )
        assertEquals(allowed.storeUrl, allowedCompanionStoreUrl(allowed))
        val refused =
            CompanionApp(
                platform = DevicePlatform.ANDROID,
                packageId = "com.acme.demo",
                storeUrl = "https://mirror.example/app",
            )
        assertNull(allowedCompanionStoreUrl(refused))
    }

    @Test
    fun `search filters android devices by model vendor and aliases and groups by category`() {
        val catalog =
            DeviceCatalog(
                schemaVersion = 1,
                updated = "2026-12-19",
                devices =
                    listOf(
                        device(
                            id = "apple-watch",
                            vendor = "apple",
                            model = "Apple Watch",
                            category = DeviceCategory.WEARABLES,
                            routes = listOf(route(DevicePlatform.IOS, DeviceRouteKind.HEALTHKIT)),
                        ),
                        device(
                            id = "withings-bpm",
                            vendor = "withings",
                            model = "Withings BPM Connect",
                            category = DeviceCategory.BLOOD_PRESSURE,
                            aliases = listOf("BPM Connect"),
                        ),
                        device(
                            id = "oura-ring",
                            vendor = "oura",
                            model = "Oura Ring",
                            category = DeviceCategory.RINGS_BANDS,
                        ),
                    ),
            )
        assertEquals(listOf("withings-bpm", "oura-ring"), filteredAndroidDevices(catalog, "", null).map { it.id })
        assertEquals(listOf("withings-bpm"), filteredAndroidDevices(catalog, "bpm", null).map { it.id })
        assertEquals(listOf("oura-ring"), filteredAndroidDevices(catalog, "ring", null).map { it.id })
        assertEquals(
            listOf("oura-ring"),
            filteredAndroidDevices(catalog, "", DeviceCategory.RINGS_BANDS).map { it.id },
        )
        val groups = groupedDevicesByCategory(filteredAndroidDevices(catalog, "", null))
        assertEquals(listOf(DeviceCategory.RINGS_BANDS, DeviceCategory.BLOOD_PRESSURE), groups.map { it.first })
        assertNotNull(groups.first { it.first == DeviceCategory.BLOOD_PRESSURE }.second.firstOrNull())
    }

    private fun isAllowedStore(url: String): Boolean = isAllowedCompanionStoreUrl(url, DevicePlatform.ANDROID, "com.acme.demo")

    private fun device(
        id: String,
        vendor: String,
        model: String,
        category: DeviceCategory,
        aliases: List<String> = emptyList(),
        routes: List<DeviceRoute> = listOf(route(DevicePlatform.ANDROID, DeviceRouteKind.HEALTH_CONNECT)),
    ): Device =
        Device(
            id = id,
            vendor = vendor,
            model = model,
            category = category,
            availability = DeviceAvailability.AVAILABLE,
            routes = routes,
            aliases = aliases,
        )

    private fun route(
        platform: DevicePlatform,
        kind: DeviceRouteKind,
    ): DeviceRoute =
        DeviceRoute(
            platform = platform,
            kind = kind,
            status = if (kind == DeviceRouteKind.HEALTH_CONNECT) DeviceRouteStatus.VIA_RELAY else DeviceRouteStatus.PLANNED,
        )
}
