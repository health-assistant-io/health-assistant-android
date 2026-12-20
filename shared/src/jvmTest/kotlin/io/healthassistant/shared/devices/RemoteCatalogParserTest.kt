package io.healthassistant.shared.devices

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteCatalogParserTest {
    @Test
    fun `golden fixture parses into the device catalog and integration overlay`() {
        val catalog = RemoteCatalogParser.parse(fixture())
        assertEquals(1, catalog.schemaVersion)
        assertEquals("2026-12-19.1", catalog.catalogVersion)
        assertEquals("sha256:2222222222222222222222222222222222222222222222222222222222222222", catalog.catalogEtag)
        assertEquals("2026-12-19T00:00:00Z", catalog.generatedAt)
        assertEquals("2026-12-19", catalog.devices.updated)
        val device = catalog.devices.find("galaxy-watch")!!
        assertEquals("samsung", device.vendor)
        assertEquals(DeviceCategory.WEARABLES, device.category)
        assertEquals(DeviceRouteStatus.VIA_RELAY, device.route(DevicePlatform.ANDROID, DeviceRouteKind.HEALTH_CONNECT)?.status)
        val withings = catalog.integrations["withings"]!!
        assertTrue(withings.installed)
        assertTrue(withings.enabled)
        assertEquals("1.1.0", withings.version)
        assertFalse(withings.updateAvailable)
        assertFalse(withings.requiresCoreUpgrade)
        assertFalse(withings.incompatible)
        assertFalse(withings.revoked)
        assertEquals("withings", catalog.installed.single().integrationId)
        assertEquals("ACTIVE", catalog.installed.single().status)
        assertTrue(catalog.installed.single().enabled)
    }

    @Test
    fun `unknown fields are tolerated at every object level`() {
        val extended =
            fixture()
                .replaceFirst(
                    "\"feature\": \"device_catalog\",",
                    "\"feature\": \"device_catalog\",\n  \"futureTopLevel\": {\"anything\": [1, 2, 3]},",
                ).replaceFirst(
                    "\"installed\": true,",
                    "\"installed\": true,\n      \"futureIntegrationField\": {\"nested\": true},",
                ).replaceFirst(
                    "\"vendor\": \"samsung\",",
                    "\"vendor\": \"samsung\",\n        \"futureDeviceField\": \"value\",",
                )
        val catalog = RemoteCatalogParser.parse(extended)
        assertNotNull(catalog.devices.find("galaxy-watch"))
        assertTrue(catalog.integrations.getValue("withings").installed)
    }

    @Test
    fun `integration flags and installed overlay merge by integration id`() {
        val catalog =
            RemoteCatalogParser.parse(
                catalogJson(
                    integrations =
                        """
                        [
                          {"id":"withings","installed":false,"enabled":false,
                           "updateAvailable":true,"requiresCoreUpgrade":true,
                           "incompatible":true,"revoked":true,"unknown":1},
                          {"id":"dexcom","installed":false,"enabled":false,
                           "updateAvailable":false,"requiresCoreUpgrade":false,
                           "incompatible":false,"revoked":false}
                        ]
                        """.trimIndent(),
                    installed =
                        """
                        [
                          {"integrationId":"withings","enabled":true,"status":"ACTIVE"},
                          {"integrationId":"dexcom","enabled":false,"status":"PAUSED"}
                        ]
                        """.trimIndent(),
                ),
            )
        val withings = catalog.integrations.getValue("withings")
        assertTrue("installed list marks it installed", withings.installed)
        assertTrue("enabled survives the OR merge", withings.enabled)
        assertTrue(withings.updateAvailable)
        assertTrue(withings.requiresCoreUpgrade)
        assertTrue(withings.incompatible)
        assertTrue(withings.revoked)
        assertEquals("ACTIVE", withings.status)
        val dexcom = catalog.integrations.getValue("dexcom")
        assertTrue(dexcom.installed)
        assertFalse(dexcom.enabled)
        assertEquals("PAUSED", dexcom.status)
    }

    @Test
    fun `invalid integration or installed rows are skipped without dropping the catalog`() {
        val catalog =
            RemoteCatalogParser.parse(
                catalogJson(
                    integrations =
                        """
                        [
                          {"id":"","installed":true},
                          42,
                          {"id":"withings","installed":true,"enabled":true}
                        ]
                        """.trimIndent(),
                    installed = """["junk", {"integrationId":"","enabled":true}, {"integrationId":"withings","status":"ACTIVE"}]""",
                ),
            )
        assertEquals(setOf("withings"), catalog.integrations.keys)
        assertEquals(1, catalog.installed.size)
        assertEquals("withings", catalog.installed.single().integrationId)
        assertTrue("status ACTIVE implies enabled when the boolean is absent", catalog.installed.single().enabled)
    }

    @Test
    fun `missing updated is derived from generatedAt`() {
        val catalog = RemoteCatalogParser.parse(catalogJson())
        assertEquals("2026-12-19", catalog.devices.updated)
    }

    @Test
    fun `oversized response is rejected as too large before parsing`() {
        val error =
            runCatching { RemoteCatalogParser.parse(" ".repeat(REMOTE_CATALOG_MAX_BYTES + 1)) }
                .exceptionOrNull() as RemoteCatalogException
        assertEquals(CatalogUnavailableReason.TOO_LARGE, error.reason)
    }

    @Test
    fun `malformed documents and bad required fields are typed malformed`() {
        listOf(
            "{not json",
            "[]",
            "{\"schemaVersion\":1}",
            catalogJson().replace("\"feature\": \"device_catalog\"", "\"feature\": \"other\""),
            catalogJson().replace("\"schemaVersion\": 1", "\"schemaVersion\": 0"),
            catalogJson().replace("\"schemaVersion\": 1", "\"schemaVersion\": \"1\""),
            catalogJson().replace("\"catalogVersion\": \"2026-12-19.1\"", "\"catalogVersion\": \"\""),
            catalogJson().replace("\"catalogEtag\": \"sha256:etag\"", "\"catalogEtag\": null"),
            catalogJson().replace("\"generatedAt\": \"2026-12-19T00:00:00Z\"", "\"generatedAt\": \"yesterday\""),
            catalogJson(devices = """{"schemaVersion":1,"devices":[]}"""),
            catalogJson(devices = """{"schemaVersion":1,"devices":[{"id":"bad id"}]}"""),
            catalogJson(integrations = "{}"),
            catalogJson(installed = "{}"),
        ).forEach { source ->
            val error =
                runCatching { RemoteCatalogParser.parse(source) }
                    .exceptionOrNull() as RemoteCatalogException
            assertEquals(source.take(80), CatalogUnavailableReason.MALFORMED, error.reason)
        }
    }

    @Test
    fun `unknown device category skips only that device`() {
        val catalog =
            RemoteCatalogParser.parse(
                catalogJson(
                    devices =
                        """
                        {"schemaVersion":1,"devices":[
                          $DEVICE_ROW,
                          {"id":"future","vendor":"acme","model":"Future","category":"smart_glasses","availability":"available",
                           "routes":[{"platform":"android","kind":"health_connect","status":"via_relay"}]}
                        ]}
                        """.trimIndent(),
                ),
            )
        assertEquals(listOf("galaxy-watch"), catalog.devices.devices.map { it.id })
    }

    @Test
    fun `unreported optional display and extra integration fields do not affect parsing`() {
        val catalog =
            RemoteCatalogParser.parse(
                catalogJson(
                    integrations =
                        """
                        [{"id":"withings","installed":true,"enabled":true,
                          "display":{"title":"Withings","summary":"Sync","locales":{"de":{"title":"Mit Withings"}}},
                          "links":[{"kind":"docs","url":"https://example.invalid"}],
                          "reasonKey":null}]
                        """.trimIndent(),
                    installed = "[]",
                ),
            )
        val withings = catalog.integrations.getValue("withings")
        assertTrue(withings.installed)
        assertTrue(withings.enabled)
        assertNull(withings.status)
        assertNull(withings.version)
    }

    private fun fixture(): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream("fixtures/catalog.json")) {
            "shared catalog fixture is missing"
        }.use { it.readBytes().decodeToString() }

    private fun catalogJson(
        devices: String = """{"schemaVersion":1,"devices":[$DEVICE_ROW]}""",
        integrations: String = """[{"id":"withings","version":"1.1.0","installed":true,"enabled":true}]""",
        installed: String = """[{"integrationId":"withings","enabled":true,"status":"ACTIVE"}]""",
    ): String =
        """
        {
          "schemaVersion": 1,
          "feature": "device_catalog",
          "catalogVersion": "2026-12-19.1",
          "catalogEtag": "sha256:etag",
          "generatedAt": "2026-12-19T00:00:00Z",
          "integrations": $integrations,
          "devices": $devices,
          "installed": $installed
        }
        """.trimIndent()

    private companion object {
        const val DEVICE_ROW =
            """{"id":"galaxy-watch","vendor":"samsung","model":"Samsung Galaxy Watch","category":"wearables",
               "aliases":["Galaxy Watch"],"availability":"available",
               "routes":[{"platform":"android","kind":"health_connect","status":"via_relay"}]}"""
    }
}
