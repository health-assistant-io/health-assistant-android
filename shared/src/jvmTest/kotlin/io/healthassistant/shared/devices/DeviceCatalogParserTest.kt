package io.healthassistant.shared.devices

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceCatalogParserTest {

    @Test
    fun `valid document parses every field`() {
        val catalog =
            parseDeviceCatalog(
                catalog(
                    device(
                        id = "demo-scale",
                        vendor = "acme",
                        model = "Demo Scale",
                        category = "scales_body",
                        availability = "planned",
                        routes =
                            routes(
                                route(
                                    platform = "android",
                                    kind = "cloud",
                                    status = "supported",
                                    integrationId = "withings",
                                ),
                            ),
                        aliases = """["Demo Scale","DS-1"]""",
                        companionApps =
                            """{"android":{"packageId":"com.acme.demo","storeUrl":"$PLAY_STORE_URL"}}""",
                        icon = "demo-scale",
                        notes = "Example note.",
                    ),
                ),
            )
        assertEquals(1, catalog.schemaVersion)
        assertEquals("2026-12-19", catalog.updated)
        val device = catalog.find("demo-scale")!!
        assertEquals("acme", device.vendor)
        assertEquals("Demo Scale", device.model)
        assertEquals(DeviceCategory.SCALES_BODY, device.category)
        assertEquals(DeviceAvailability.PLANNED, device.availability)
        assertEquals(listOf("Demo Scale", "DS-1"), device.aliases)
        assertEquals("demo-scale", device.icon)
        assertEquals("Example note.", device.notes)
        val route = device.routes.single()
        assertEquals(DevicePlatform.ANDROID, route.platform)
        assertEquals(DeviceRouteKind.CLOUD, route.kind)
        assertEquals(DeviceRouteStatus.SUPPORTED, route.status)
        assertEquals("withings", route.integrationId)
        val app = device.companionApp(DevicePlatform.ANDROID)!!
        assertEquals(DevicePlatform.ANDROID, app.platform)
        assertEquals("com.acme.demo", app.packageId)
        assertEquals(PLAY_STORE_URL, app.storeUrl)
    }

    @Test
    fun `unknown fields are tolerated at every object level`() {
        val catalog =
            parseDeviceCatalog(
                catalog(
                    device(
                        id = "demo",
                        routes = routes(route(extraFields = "\"futureRouteField\":{\"nested\":[1,2,3]}")),
                        companionApps =
                            """{"android":{"packageId":"com.acme.demo","storeUrl":"$PLAY_STORE_URL","futureAppField":true}}""",
                        extraFields = "\"futureDeviceField\":\"value\"",
                    ),
                    extraTopLevel = "\"futureTopLevel\":{\"anything\":[1,2,3]}",
                ),
            )
        val device = catalog.find("demo")!!
        assertEquals(1, device.routes.size)
        assertEquals("com.acme.demo", device.companionApp(DevicePlatform.ANDROID)?.packageId)
    }

    @Test
    fun `unknown device category skips only that device`() {
        val catalog =
            parseDeviceCatalog(
                catalog(
                    device(id = "known"),
                    device(id = "future", category = "smart_glasses"),
                ),
            )
        assertEquals(listOf("known"), catalog.devices.map { it.id })
    }

    @Test
    fun `unknown device availability skips only that device`() {
        val catalog =
            parseDeviceCatalog(
                catalog(
                    device(id = "known"),
                    device(id = "future", availability = "discontinued"),
                ),
            )
        assertEquals(listOf("known"), catalog.devices.map { it.id })
    }

    @Test
    fun `unknown route platform kind or status skips the route`() {
        val catalog =
            parseDeviceCatalog(
                catalog(
                    device(
                        id = "platform",
                        routes =
                            routes(
                                route(platform = "windows"),
                                route(platform = "android", kind = "health_connect", status = "via_relay"),
                            ),
                    ),
                    device(
                        id = "kind",
                        routes =
                            routes(
                                route(kind = "bluetooth"),
                                route(platform = "android", kind = "health_connect", status = "planned"),
                            ),
                    ),
                    device(
                        id = "status",
                        routes =
                            routes(
                                route(status = "beta"),
                                route(platform = "android", kind = "health_connect", status = "via_relay"),
                            ),
                    ),
                ),
            )
        assertEquals(listOf("platform", "kind", "status"), catalog.devices.map { it.id })
        assertEquals(DeviceRouteKind.HEALTH_CONNECT, catalog.find("platform")!!.routes.single().kind)
        assertEquals(DeviceRouteStatus.PLANNED, catalog.find("kind")!!.routes.single().status)
        assertEquals(DeviceRouteStatus.VIA_RELAY, catalog.find("status")!!.routes.single().status)
    }

    @Test
    fun `device with only unusable routes is skipped`() {
        val catalog =
            parseDeviceCatalog(
                catalog(
                    device(id = "known"),
                    device(id = "future", routes = routes(route(kind = "bluetooth"))),
                ),
            )
        assertEquals(listOf("known"), catalog.devices.map { it.id })
    }

    @Test
    fun `higher schema version is parsed best-effort`() {
        val catalog = parseDeviceCatalog(catalog(device(id = "future-device"), schemaVersion = 2))
        assertEquals(2, catalog.schemaVersion)
        assertEquals(listOf("future-device"), catalog.devices.map { it.id })
    }

    @Test
    fun `invalid document shape and required top-level fields are rejected`() {
        val validDevice = device()
        assertRejected("{not valid json")
        assertRejected("[]")
        assertRejected("{\"updated\":\"2026-12-19\",\"devices\":[$validDevice]}")
        assertRejected("{\"schemaVersion\":0,\"updated\":\"2026-12-19\",\"devices\":[$validDevice]}")
        assertRejected("{\"schemaVersion\":-1,\"updated\":\"2026-12-19\",\"devices\":[$validDevice]}")
        assertRejected("{\"schemaVersion\":\"1\",\"updated\":\"2026-12-19\",\"devices\":[$validDevice]}")
        assertRejected("{\"schemaVersion\":true,\"updated\":\"2026-12-19\",\"devices\":[$validDevice]}")
        assertRejected(catalog(validDevice, updated = "19-12-2026"))
        assertRejected(catalog(validDevice, updated = "2026-13-40"))
        assertRejected(catalog(validDevice, updated = "2026-02-30"))
        assertRejected("{\"schemaVersion\":1,\"updated\":\"2026-12-19\",\"devices\":[]}")
        assertRejected("{\"schemaVersion\":1,\"updated\":\"2026-12-19\",\"devices\":{}}")
        assertRejected("{\"schemaVersion\":1,\"updated\":\"2026-12-19\"}")
    }

    @Test
    fun `document with no usable devices is rejected`() {
        assertRejected(catalog(device(id = "Bad ID")))
    }

    @Test
    fun `more than five hundred devices and oversized input are rejected`() {
        val devices = (0..500).joinToString(",") { device(id = "device-$it") }
        val json = """{"schemaVersion":1,"updated":"2026-12-19","devices":[$devices]}"""
        val message = assertRejected(json)
        assertTrue(message.contains("500"))
        val oversized = assertRejected(" ".repeat(2 * 1024 * 1024 + 1))
        assertTrue(oversized.contains("large"))
    }

    @Test
    fun `duplicate device ids keep the first occurrence`() {
        val catalog =
            parseDeviceCatalog(
                catalog(
                    device(id = "same-id", model = "First"),
                    device(id = "same-id", model = "Second"),
                ),
            )
        assertEquals(1, catalog.devices.size)
        assertEquals("First", catalog.find("same-id")!!.model)
    }

    @Test
    fun `invalid required device fields skip only that row`() {
        val catalog =
            parseDeviceCatalog(
                catalog(
                    device(id = "valid"),
                    device(id = "Bad ID"),
                    device(id = "bad-vendor", vendor = "Acme Inc"),
                    device(id = "blank-model", model = "   "),
                    device(id = "no-routes", routes = "[]"),
                    device(id = "bad-routes", routes = "{}"),
                ),
            )
        assertEquals(listOf("valid"), catalog.devices.map { it.id })
    }

    @Test
    fun `non-object device rows are skipped`() {
        val json =
            """{"schemaVersion":1,"updated":"2026-12-19","devices":[42,"junk",${device(id = "valid")}]}"""
        val catalog = parseDeviceCatalog(json)
        assertEquals(listOf("valid"), catalog.devices.map { it.id })
    }

    @Test
    fun `route kind platform and status coherence is enforced`() {
        assertNotNull(parseDeviceWithRoute(route(platform = "android", kind = "health_connect", status = "via_relay")))
        assertNotNull(parseDeviceWithRoute(route(platform = "android", kind = "health_connect", status = "planned")))
        assertNull(parseDeviceWithRoute(route(platform = "android", kind = "health_connect", status = "supported")))
        assertNull(parseDeviceWithRoute(route(platform = "android", kind = "health_connect", status = "no_public_api")))
        assertNull(parseDeviceWithRoute(route(platform = "ios", kind = "health_connect", status = "planned")))

        assertNotNull(parseDeviceWithRoute(route(platform = "android", kind = "gadgetbridge", status = "planned")))
        assertNull(parseDeviceWithRoute(route(platform = "android", kind = "gadgetbridge", status = "supported")))
        assertNull(parseDeviceWithRoute(route(platform = "ios", kind = "gadgetbridge", status = "planned")))

        assertNotNull(parseDeviceWithRoute(route(platform = "ios", kind = "apple_export", status = "planned")))
        assertNull(parseDeviceWithRoute(route(platform = "ios", kind = "apple_export", status = "via_relay")))
        assertNull(parseDeviceWithRoute(route(platform = "android", kind = "apple_export", status = "planned")))

        assertNotNull(parseDeviceWithRoute(route(platform = "ios", kind = "healthkit", status = "planned")))
        assertNull(parseDeviceWithRoute(route(platform = "ios", kind = "healthkit", status = "supported")))
        assertNull(parseDeviceWithRoute(route(platform = "ios", kind = "healthkit", status = "via_relay")))
        assertNull(parseDeviceWithRoute(route(platform = "android", kind = "healthkit", status = "planned")))
    }

    @Test
    fun `cloud routes require integrationId except no_public_api`() {
        val supported =
            parseDeviceWithRoute(
                route(platform = "android", kind = "cloud", status = "supported", integrationId = "withings"),
            )
        assertEquals("withings", supported!!.routes.single().integrationId)
        val planned =
            parseDeviceWithRoute(
                route(platform = "ios", kind = "cloud", status = "planned", integrationId = "future-vendor"),
            )
        assertEquals("future-vendor", planned!!.routes.single().integrationId)
        assertNull(parseDeviceWithRoute(route(platform = "android", kind = "cloud", status = "planned")))
        assertNull(
            parseDeviceWithRoute(
                route(
                    platform = "android",
                    kind = "cloud",
                    status = "planned",
                    extraFields = "\"integrationId\":null",
                ),
            ),
        )
        assertNull(
            parseDeviceWithRoute(
                route(platform = "android", kind = "cloud", status = "planned", integrationId = "Bad Id"),
            ),
        )
        val noApi = parseDeviceWithRoute(route(platform = "android", kind = "cloud", status = "no_public_api"))
        assertNotNull(noApi)
        assertNull(noApi!!.routes.single().integrationId)
        assertNull(
            parseDeviceWithRoute(
                route(platform = "android", kind = "cloud", status = "no_public_api", integrationId = "withings"),
            ),
        )
        assertNull(
            parseDeviceWithRoute(
                route(platform = "android", kind = "cloud", status = "via_relay", integrationId = "withings"),
            ),
        )
        assertNull(
            parseDeviceWithRoute(
                route(
                    platform = "android",
                    kind = "health_connect",
                    status = "via_relay",
                    integrationId = "withings",
                ),
            ),
        )
    }

    @Test
    fun `duplicate platform and kind route keeps the first`() {
        val catalog =
            parseDeviceCatalog(
                catalog(
                    device(
                        id = "demo",
                        routes =
                            routes(
                                route(kind = "health_connect", status = "planned"),
                                route(kind = "health_connect", status = "via_relay"),
                            ),
                    ),
                ),
            )
        val route = catalog.find("demo")!!.routes.single()
        assertEquals(DeviceRouteStatus.PLANNED, route.status)
    }

    @Test
    fun `companion apps parse valid android and ios entries`() {
        val catalog =
            parseDeviceCatalog(
                catalog(
                    device(
                        id = "demo",
                        companionApps =
                            """{
                                "android":{"packageId":"com.acme.demo","storeUrl":"$PLAY_STORE_URL","futureAppField":true},
                                "ios":{"packageId":"com.acme.demo-app","storeUrl":"https://apps.apple.com/app/id123456789"},
                                "windows":{"packageId":"com.acme.win","storeUrl":"https://example.com/win"}
                            }""",
                    ),
                ),
            )
        val apps = catalog.find("demo")!!.companionApps
        assertEquals(setOf(DevicePlatform.ANDROID, DevicePlatform.IOS), apps.keys)
        assertEquals("com.acme.demo", apps[DevicePlatform.ANDROID]!!.packageId)
        assertEquals("com.acme.demo-app", apps[DevicePlatform.IOS]!!.packageId)
    }

    @Test
    fun `invalid companion app entries are dropped without dropping the device`() {
        val catalog =
            parseDeviceCatalog(
                catalog(
                    device(
                        id = "demo",
                        companionApps =
                            """{
                                "android":{"packageId":"nodots","storeUrl":"$PLAY_STORE_URL"},
                                "ios":{"packageId":"com.acme.demo","storeUrl":"http://apps.apple.com/app/id1"},
                                "future":{"packageId":"com.acme.future","storeUrl":"https://example.com/app"}
                            }""",
                    ),
                    device(
                        id = "not-object",
                        companionApps = "[]",
                    ),
                    device(
                        id = "userinfo",
                        companionApps =
                            """{"android":{"packageId":"com.acme.demo","storeUrl":"https://user@play.google.com/store/apps/details?id=com.acme.demo"}}""",
                    ),
                    device(
                        id = "not-a-map-entry",
                        companionApps = """{"android":"com.acme.demo"}""",
                    ),
                ),
            )
        assertEquals(listOf("demo", "not-object", "userinfo", "not-a-map-entry"), catalog.devices.map { it.id })
        assertTrue(catalog.find("demo")!!.companionApps.isEmpty())
        assertTrue(catalog.find("not-object")!!.companionApps.isEmpty())
        assertTrue(catalog.find("userinfo")!!.companionApps.isEmpty())
        assertTrue(catalog.find("not-a-map-entry")!!.companionApps.isEmpty())
    }

    @Test
    fun `malformed optional device fields degrade locally`() {
        val catalog =
            parseDeviceCatalog(
                catalog(
                    device(
                        id = "demo",
                        aliases = """[" Demo ","","Demo","${"x".repeat(81)}",42,"Demo","Other"]""",
                        icon = "https://cdn.example.com/icon.png",
                        notes = "x".repeat(2001),
                    ),
                ),
            )
        val device = catalog.find("demo")!!
        assertEquals(listOf("Demo", "Other"), device.aliases)
        assertNull(device.icon)
        assertNull(device.notes)
    }

    @Test
    fun `catalog lookup category and android filtering helpers`() {
        val catalog =
            parseDeviceCatalog(
                catalog(
                    device(
                        id = "apple-like",
                        routes = routes(route(platform = "ios", kind = "healthkit", status = "planned")),
                    ),
                    device(
                        id = "galaxy-like",
                        routes =
                            routes(
                                route(platform = "android", kind = "health_connect", status = "via_relay"),
                                route(platform = "ios", kind = "healthkit", status = "planned"),
                            ),
                    ),
                    device(
                        id = "scale",
                        category = "scales_body",
                        routes = routes(route(platform = "android", kind = "health_connect", status = "planned")),
                    ),
                ),
            )
        assertEquals("galaxy-like", catalog.find("galaxy-like")!!.id)
        assertNull(catalog.find("missing"))
        assertEquals(listOf("apple-like", "galaxy-like"), catalog.forCategory(DeviceCategory.WEARABLES).map { it.id })
        assertEquals(listOf("galaxy-like", "scale"), catalog.androidDevices().map { it.id })
        val galaxy = catalog.find("galaxy-like")!!
        assertEquals(1, galaxy.androidRoutes.size)
        assertEquals(DevicePlatform.ANDROID, galaxy.androidRoutes.single().platform)
        assertEquals(
            DeviceRouteKind.HEALTH_CONNECT,
            galaxy.route(DevicePlatform.ANDROID, DeviceRouteKind.HEALTH_CONNECT)!!.kind,
        )
        assertNull(galaxy.route(DevicePlatform.ANDROID, DeviceRouteKind.CLOUD))
    }
}

private const val PLAY_STORE_URL = "https://play.google.com/store/apps/details?id=com.acme.demo"

private fun catalog(
    vararg devices: String,
    updated: String = "2026-12-19",
    schemaVersion: Int = 1,
    extraTopLevel: String = "",
): String {
    val fields =
        mutableListOf(
            "\"schemaVersion\":$schemaVersion",
            "\"updated\":\"$updated\"",
            "\"devices\":[${devices.joinToString(",")}]",
        )
    if (extraTopLevel.isNotEmpty()) fields.add(extraTopLevel)
    return fields.joinToString(prefix = "{", postfix = "}")
}

private fun device(
    id: String = "demo-watch",
    vendor: String = "acme",
    model: String = "Demo Watch",
    category: String = "wearables",
    availability: String = "available",
    routes: String = "[" + route() + "]",
    aliases: String? = null,
    companionApps: String? = null,
    icon: String? = null,
    notes: String? = null,
    extraFields: String = "",
): String {
    val fields =
        mutableListOf(
            "\"id\":\"$id\"",
            "\"vendor\":\"$vendor\"",
            "\"model\":\"$model\"",
            "\"category\":\"$category\"",
            "\"availability\":\"$availability\"",
            "\"routes\":$routes",
        )
    aliases?.let { fields.add("\"aliases\":$it") }
    companionApps?.let { fields.add("\"companionApps\":$it") }
    icon?.let { fields.add("\"icon\":\"$it\"") }
    notes?.let { fields.add("\"notes\":\"$it\"") }
    if (extraFields.isNotEmpty()) fields.add(extraFields)
    return fields.joinToString(prefix = "{", postfix = "}")
}

private fun route(
    platform: String = "android",
    kind: String = "health_connect",
    status: String = "via_relay",
    integrationId: String? = null,
    extraFields: String = "",
): String {
    val fields =
        mutableListOf(
            "\"platform\":\"$platform\"",
            "\"kind\":\"$kind\"",
            "\"status\":\"$status\"",
        )
    integrationId?.let { fields.add("\"integrationId\":\"$it\"") }
    if (extraFields.isNotEmpty()) fields.add(extraFields)
    return fields.joinToString(prefix = "{", postfix = "}")
}

private fun routes(vararg rows: String): String = rows.joinToString(prefix = "[", postfix = "]")

private fun parseDeviceWithRoute(routeJson: String): Device? {
    val json =
        catalog(
            device(id = "valid"),
            device(id = "demo", routes = routes(routeJson)),
        )
    return parseDeviceCatalog(json).find("demo")
}

private fun assertRejected(json: String): String {
    try {
        parseDeviceCatalog(json)
    } catch (error: DeviceCatalogException) {
        assertTrue(!error.message.isNullOrBlank())
        return error.message.orEmpty()
    }
    throw AssertionError("expected DeviceCatalogException")
}
