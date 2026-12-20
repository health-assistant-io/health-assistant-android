package io.healthassistant.android.devices

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import io.healthassistant.android.alerts.AlertRulesRepository
import io.healthassistant.android.data.AndroidConnectionPurgeSideEffects
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class DeviceCatalogCacheTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun cacheAndStore(): Pair<DataStoreDeviceCatalogCache, DataStore<Preferences>> {
        val store =
            PreferenceDataStoreFactory.create(
                scope = scope,
                produceFile = { File(temp.newFolder(), "catalog.preferences_pb") },
            )
        return DataStoreDeviceCatalogCache(ApplicationProvider.getApplicationContext<Context>(), store) to store
    }

    private fun cache(): DataStoreDeviceCatalogCache = cacheAndStore().first

    @Test
    fun `last-good overlay round-trips with etag version and fetch time`() =
        runBlocking {
            val cache = cache()
            val catalog = parsedCatalog()
            val raw = catalogFixtureJson()

            cache.save("conn-a", "https://a.example", catalog, raw, 1_000L)

            val loaded = cache.load("conn-a", "https://a.example")
            assertNotNull(loaded)
            assertEquals("2026-12-19.1", loaded!!.catalog.catalogVersion)
            assertEquals("sha256:etag", loaded.catalog.catalogEtag)
            assertEquals(
                "galaxy-watch",
                loaded.catalog.devices.devices
                    .single()
                    .id,
            )
            assertEquals(raw, loaded.rawJson)
            assertEquals(1_000L, loaded.fetchedAtMs)
        }

    @Test
    fun `a changed server address drops the previous server overlay`() =
        runBlocking {
            val cache = cache()
            cache.save("conn-a", "https://a.example", parsedCatalog(), catalogFixtureJson(), 1_000L)

            assertNull(cache.load("conn-a", "https://b.example"))

            assertNull("the stale entry is cleared", cache.load("conn-a", "https://a.example"))
        }

    @Test
    fun `clear removes one connection and leaves another`() =
        runBlocking {
            val cache = cache()
            cache.save("conn-a", "https://a.example", parsedCatalog(), catalogFixtureJson(), 1_000L)
            cache.save("conn-b", "https://b.example", parsedCatalog(), catalogFixtureJson(), 2_000L)

            cache.clear("conn-a")

            assertNull(cache.load("conn-a", "https://a.example"))
            assertNotNull(cache.load("conn-b", "https://b.example"))
        }

    @Test
    fun `clearAll removes every connection overlay`() =
        runBlocking {
            val cache = cache()
            cache.save("conn-a", "https://a.example", parsedCatalog(), catalogFixtureJson(), 1_000L)
            cache.save("conn-b", "https://b.example", parsedCatalog(), catalogFixtureJson(), 2_000L)

            cache.clearAll()

            assertNull(cache.load("conn-a", "https://a.example"))
            assertNull(cache.load("conn-b", "https://b.example"))
        }

    @Test
    fun `corrupt cached envelope is dropped and cleared`() =
        runBlocking {
            val (cache, store) = cacheAndStore()
            val key = stringPreferencesKey("catalog_conn-a")
            store.edit { it[key] = "{not json" }

            assertNull(cache.load("conn-a", "https://a.example"))

            assertNull(store.data.first()[key])
        }

    @Test
    fun `etag or version mismatch is dropped and cleared`() =
        runBlocking {
            val (cache, store) = cacheAndStore()
            val key = stringPreferencesKey("catalog_conn-a")
            cache.save("conn-a", "https://a.example", parsedCatalog(), catalogFixtureJson(), 1_000L)
            listOf("etag", "version").forEach { field ->
                val envelope = JSONObject(store.data.first()[key]!!).put(field, "tampered")
                store.edit { it[key] = envelope.toString() }

                assertNull("$field mismatch must not be shown", cache.load("conn-a", "https://a.example"))
                assertNull("$field mismatch clears the entry", store.data.first()[key])

                cache.save("conn-a", "https://a.example", parsedCatalog(), catalogFixtureJson(), 1_000L)
            }
        }

    @Test
    fun `connection purge side effect clears the stored overlay`() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val cache = DataStoreDeviceCatalogCache(context)
            cache.clearAll()
            try {
                cache.save("conn-a", "https://a.example", parsedCatalog(), catalogFixtureJson(), 1_000L)
                val sideEffects = AndroidConnectionPurgeSideEffects(context, AlertRulesRepository(context))

                sideEffects.clearDeviceCatalog("conn-a")

                assertNull(cache.load("conn-a", "https://a.example"))
            } finally {
                cache.clearAll()
            }
        }
}
