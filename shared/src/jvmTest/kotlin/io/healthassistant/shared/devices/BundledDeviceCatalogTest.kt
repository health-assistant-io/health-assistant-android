package io.healthassistant.shared.devices

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BundledDeviceCatalogTest {
    @Test
    fun `bundled catalog parses the curated catalog and covers all 6 categories`() {
        val catalog = parseDeviceCatalog(defaultDeviceCatalogJson)
        assertEquals(DEVICE_CATALOG_SCHEMA_VERSION, catalog.schemaVersion)
        assertTrue(catalog.updated.matches(Regex("^\\d{4}-\\d{2}-\\d{2}$")))
        assertTrue(catalog.devices.size >= 28)
        assertEquals(catalog.devices.size, catalog.devices.map { it.id }.toSet().size)
        assertTrue(catalog.devices.map { it.id }.toSet().containsAll(REQUIRED_DEVICE_IDS))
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
        assertEquals(catalog.devices.size, BundledDeviceCatalog.catalog.devices.size)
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

    private companion object {
        val REQUIRED_DEVICE_IDS =
            setOf(
                "apple-watch",
                "galaxy-watch",
                "garmin-watch",
                "pixel-watch",
                "fitbit-tracker",
                "huawei-watch",
                "huawei-band",
                "xiaomi-smart-band",
                "amazfit-band",
                "oura-ring",
                "whoop-strap",
                "ultrahuman-ring",
                "polar-watch",
                "withings-scanwatch",
                "withings-bpm-connect",
                "withings-bpm-core",
                "withings-body-plus",
                "withings-body-comp",
                "omron-evolv",
                "omron-m7",
                "dexcom-g6",
                "dexcom-g7",
                "dexcom-one",
                "freestyle-libre-2",
                "freestyle-libre-3",
                "renpho-scale",
                "eufy-scale",
                "tanita-scale",
                "masimo-mightysat",
                "wellue-o2ring",
                "withings-thermo",
                "withings-beamo",
            )
    }
}
