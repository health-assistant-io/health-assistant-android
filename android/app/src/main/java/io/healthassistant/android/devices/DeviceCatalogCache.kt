package io.healthassistant.android.devices

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.healthassistant.shared.devices.RemoteCatalog
import io.healthassistant.shared.devices.RemoteCatalogParser
import kotlinx.coroutines.flow.first
import org.json.JSONObject

private val Context.deviceCatalogDataStore: DataStore<Preferences> by preferencesDataStore(name = "ha_device_catalog")

/** The last-good fetched catalog overlay for one connection. */
data class CachedRemoteCatalog(
    val catalog: RemoteCatalog,
    val rawJson: String,
    val fetchedAtMs: Long,
)

interface DeviceCatalogCache {
    suspend fun load(
        connectionId: String,
        baseUrl: String,
    ): CachedRemoteCatalog?

    suspend fun save(
        connectionId: String,
        baseUrl: String,
        catalog: RemoteCatalog,
        rawJson: String,
        fetchedAtMs: Long,
    )

    suspend fun clear(connectionId: String)

    suspend fun clearAll()
}

/**
 * DataStore-backed last-good catalog overlay keyed by connection id and
 * verified against the connection's base URL and catalog ETag/version. A
 * changed server address or a corrupt entry is dropped instead of shown.
 */
class DataStoreDeviceCatalogCache(
    context: Context,
    private val store: DataStore<Preferences> = context.applicationContext.deviceCatalogDataStore,
) : DeviceCatalogCache {
    override suspend fun load(
        connectionId: String,
        baseUrl: String,
    ): CachedRemoteCatalog? {
        val raw = store.data.first()[keyFor(connectionId)] ?: return null
        val envelope = runCatching { JSONObject(raw) }.getOrNull()
        if (envelope == null || envelope.optString("connectionId") != connectionId || envelope.optString("baseUrl") != baseUrl) {
            clear(connectionId)
            return null
        }
        val response = envelope.optString("response")
        val catalog = runCatching { RemoteCatalogParser.parse(response) }.getOrNull()
        if (
            catalog == null ||
            envelope.optString("etag") != catalog.catalogEtag ||
            envelope.optString("version") != catalog.catalogVersion
        ) {
            clear(connectionId)
            return null
        }
        val fetchedAtMs = envelope.optLong("fetchedAtMs", 0L)
        if (fetchedAtMs <= 0L) {
            clear(connectionId)
            return null
        }
        return CachedRemoteCatalog(catalog = catalog, rawJson = response, fetchedAtMs = fetchedAtMs)
    }

    override suspend fun save(
        connectionId: String,
        baseUrl: String,
        catalog: RemoteCatalog,
        rawJson: String,
        fetchedAtMs: Long,
    ) {
        val envelope =
            JSONObject()
                .put("connectionId", connectionId)
                .put("baseUrl", baseUrl)
                .put("etag", catalog.catalogEtag)
                .put("version", catalog.catalogVersion)
                .put("fetchedAtMs", fetchedAtMs)
                .put("response", rawJson)
        store.edit { prefs -> prefs[keyFor(connectionId)] = envelope.toString() }
    }

    override suspend fun clear(connectionId: String) {
        store.edit { prefs -> prefs.remove(keyFor(connectionId)) }
    }

    @Suppress("UNCHECKED_CAST")
    override suspend fun clearAll() {
        store.edit { prefs ->
            prefs
                .asMap()
                .keys
                .filter { it.name.startsWith(PREFIX) }
                .forEach { key -> prefs.remove(key as Preferences.Key<String>) }
        }
    }

    private fun keyFor(connectionId: String): Preferences.Key<String> = stringPreferencesKey("$PREFIX$connectionId")

    private companion object {
        const val PREFIX = "catalog_"
    }
}
