package io.healthassistant.shared.devices

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BundledDeviceCatalogTest {

    @Test
    fun `bundled catalog parses all 32 devices and covers all 6 categories`() {
        val catalog = parseDeviceCatalog(defaultDeviceCatalogJson)
        assertEquals(1, catalog.schemaVersion)
        assertEquals("2026-12-19", catalog.updated)
        assertEquals(32, catalog.devices.size)
        assertEquals(32, catalog.devices.map { it.id }.toSet().size)
        DeviceCategory.entries.forEach { category ->
            assertTrue("category ${category.wire} is empty", catalog.forCategory(category).isNotEmpty())
        }
        catalog.devices.forEach { device ->
            assertTrue("${device.id} has no routes", device.routes.isNotEmpty())
            assertTrue("${device.id} has a blank model", device.model.isNotBlank())
        }
    }

    @Test
    fun `default accessor exposes the same bundled catalog`() {
        val catalog = defaultDeviceCatalog()
        assertEquals(32, catalog.devices.size)
        assertEquals(catalog, BundledDeviceCatalog.catalog)
        assertEquals(defaultDeviceCatalogJson, BundledDeviceCatalog.json)
    }

    @Test
    fun `bundled android set excludes ios-only devices and keeps route and companion details`() {
        val catalog = defaultDeviceCatalog()
        assertNotNull(catalog.find("galaxy-watch"))
        assertFalse(catalog.androidDevices().any { it.id == "apple-watch" })
        assertTrue(catalog.androidDevices().any { it.id == "galaxy-watch" })
        val withings = catalog.find("withings-scanwatch")!!
        assertEquals("com.withings.wiscale2", withings.companionApp(DevicePlatform.ANDROID)?.packageId)
        val g7 = catalog.find("dexcom-g7")!!
        assertEquals("dexcom", g7.route(DevicePlatform.ANDROID, DeviceRouteKind.CLOUD)?.integrationId)
        assertEquals(
            DeviceRouteStatus.PLANNED,
            g7.route(DevicePlatform.ANDROID, DeviceRouteKind.CLOUD)?.status,
        )
    }
}
