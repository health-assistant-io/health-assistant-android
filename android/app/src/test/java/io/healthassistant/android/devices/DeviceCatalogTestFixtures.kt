package io.healthassistant.android.devices

import io.healthassistant.shared.devices.CatalogIntegrationOverlay
import io.healthassistant.shared.devices.DeviceCatalogParser
import io.healthassistant.shared.devices.RemoteCatalog
import io.healthassistant.shared.devices.RemoteCatalogParser

internal fun catalogFixtureJson(
    etag: String = "sha256:etag",
    version: String = "2026-12-19.1",
    deviceId: String = "galaxy-watch",
    model: String = "Samsung Galaxy Watch",
    integrationId: String = "withings",
    installed: Boolean = true,
    enabled: Boolean = true,
    updateAvailable: Boolean = false,
    requiresCoreUpgrade: Boolean = false,
    incompatible: Boolean = false,
    revoked: Boolean = false,
): String =
    """
    {
      "schemaVersion": 1,
      "feature": "device_catalog",
      "catalogVersion": "$version",
      "catalogDigest": "sha256:digest",
      "catalogEtag": "$etag",
      "generatedAt": "2026-12-19T00:00:00Z",
      "integrations": [
        {"id": "$integrationId", "version": "1.1.0", "installed": $installed, "enabled": $enabled,
         "updateAvailable": $updateAvailable, "requiresCoreUpgrade": $requiresCoreUpgrade,
         "incompatible": $incompatible, "revoked": $revoked}
      ],
      "devices": {
        "schemaVersion": 1,
        "devices": [
          {"id": "$deviceId", "vendor": "samsung", "model": "$model", "category": "wearables",
           "aliases": [], "availability": "available",
           "routes": [{"platform": "android", "kind": "health_connect", "status": "via_relay"}]}
        ]
      },
      "installed": [
        {"integrationId": "$integrationId", "enabled": $enabled, "status": "${if (enabled) "ACTIVE" else "PAUSED"}"}
      ]
    }
    """.trimIndent()

internal fun parsedCatalog(
    etag: String = "sha256:etag",
    version: String = "2026-12-19.1",
    deviceId: String = "galaxy-watch",
    model: String = "Samsung Galaxy Watch",
    integrationId: String = "withings",
    installed: Boolean = true,
    enabled: Boolean = true,
    updateAvailable: Boolean = false,
    requiresCoreUpgrade: Boolean = false,
    incompatible: Boolean = false,
    revoked: Boolean = false,
): RemoteCatalog =
    RemoteCatalogParser.parse(
        catalogFixtureJson(
            etag = etag,
            version = version,
            deviceId = deviceId,
            model = model,
            integrationId = integrationId,
            installed = installed,
            enabled = enabled,
            updateAvailable = updateAvailable,
            requiresCoreUpgrade = requiresCoreUpgrade,
            incompatible = incompatible,
            revoked = revoked,
        ),
    )

internal fun overlay(
    id: String = "withings",
    installed: Boolean = true,
    enabled: Boolean = true,
    updateAvailable: Boolean = false,
    requiresCoreUpgrade: Boolean = false,
    incompatible: Boolean = false,
    revoked: Boolean = false,
): CatalogIntegrationOverlay =
    CatalogIntegrationOverlay(
        id = id,
        installed = installed,
        enabled = enabled,
        updateAvailable = updateAvailable,
        requiresCoreUpgrade = requiresCoreUpgrade,
        incompatible = incompatible,
        revoked = revoked,
    )

internal class InMemoryDeviceCatalogCache : DeviceCatalogCache {
    data class Entry(
        val baseUrl: String,
        val catalog: RemoteCatalog,
        val rawJson: String,
        val fetchedAtMs: Long,
    )

    val entries = mutableMapOf<String, Entry>()

    override suspend fun load(
        connectionId: String,
        baseUrl: String,
    ): CachedRemoteCatalog? {
        val entry = entries[connectionId] ?: return null
        if (entry.baseUrl != baseUrl) {
            entries.remove(connectionId)
            return null
        }
        return CachedRemoteCatalog(entry.catalog, entry.rawJson, entry.fetchedAtMs)
    }

    override suspend fun save(
        connectionId: String,
        baseUrl: String,
        catalog: RemoteCatalog,
        rawJson: String,
        fetchedAtMs: Long,
    ) {
        entries[connectionId] = Entry(baseUrl, catalog, rawJson, fetchedAtMs)
    }

    override suspend fun clear(connectionId: String) {
        entries.remove(connectionId)
    }

    override suspend fun clearAll() {
        entries.clear()
    }
}

internal fun parsedDevices(
    deviceId: String,
    model: String = deviceId,
) = DeviceCatalogParser.parse(
    """
    {"schemaVersion":1,"updated":"2026-12-19","devices":[
      {"id":"$deviceId","vendor":"acme","model":"$model","category":"wearables","availability":"available",
       "routes":[{"platform":"android","kind":"health_connect","status":"via_relay"}]}
    ]}
    """.trimIndent(),
)
