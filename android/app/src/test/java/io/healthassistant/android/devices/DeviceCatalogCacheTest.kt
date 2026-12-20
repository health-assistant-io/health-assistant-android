package io.healthassistant.android.devices

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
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

    private fun cache(): DataStoreDeviceCatalogCache {
        val store =
            PreferenceDataStoreFactory.create(
                scope = scope,
                produceFile = { File(temp.newFolder(), "catalog.preferences_pb") },
            )
        return DataStoreDeviceCatalogCache(ApplicationProvider.getApplicationContext<Context>(), store)
    }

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
}
