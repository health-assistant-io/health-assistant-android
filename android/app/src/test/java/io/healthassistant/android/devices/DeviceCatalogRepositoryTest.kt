package io.healthassistant.android.devices

import io.healthassistant.shared.data.ServerFeatureCache
import io.healthassistant.shared.data.ServerFeatures
import io.healthassistant.shared.devices.CatalogRefreshResult
import io.healthassistant.shared.devices.CatalogUnavailableReason
import io.healthassistant.shared.onboarding.ConnectionCredential
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DeviceCatalogRepositoryTest {
    private val credential = ConnectionCredential("https://a.example", "conn-a")
    private val cache = InMemoryDeviceCatalogCache()

    @Before
    @After
    fun clearFeatures() = ServerFeatureCache.clear()

    private fun repository(
        now: Long = 10_000L,
        fetch: suspend (ConnectionCredential) -> CatalogRefreshResult,
    ) = DefaultDeviceCatalogRepository(cache = cache, clock = { now }, fetch = fetch)

    @Test
    fun `successful refresh persists last-good and returns the parsed overlay`() =
        runBlocking {
            val catalog = parsedCatalog(version = "2026-12-19.2")
            val raw = catalogFixtureJson(version = "2026-12-19.2")
            val repo = repository { CatalogRefreshResult.Refreshed(catalog, raw) }

            val outcome = repo.refresh(credential)

            assertTrue(outcome is CatalogRefreshOutcome.Updated)
            assertEquals("2026-12-19.2", (outcome as CatalogRefreshOutcome.Updated).catalog.catalogVersion)
            assertEquals(10_000L, outcome.fetchedAtMs)
            val cached = repo.loadCached(credential)
            assertNotNull(cached)
            assertEquals("2026-12-19.2", cached!!.catalog.catalogVersion)
            assertEquals(raw, cached.rawJson)
            assertEquals(10_000L, cached.fetchedAtMs)
        }

    @Test
    fun `unavailable refresh leaves the last-good cache empty and typed`() =
        runBlocking {
            val repo = repository { CatalogRefreshResult.Unavailable(CatalogUnavailableReason.NOT_FOUND) }

            assertEquals(
                CatalogRefreshOutcome.Unavailable(CatalogUnavailableReason.NOT_FOUND),
                repo.refresh(credential),
            )
            assertNull(repo.loadCached(credential))
        }

    @Test
    fun `feature disabled skips the fetch and keeps the existing cache`() =
        runBlocking {
            cache.save("conn-a", "https://a.example", parsedCatalog(), catalogFixtureJson(), 500L)
            ServerFeatureCache.put(credential.baseUrl, credential.integrationId, ServerFeatures.fromEnvelope(emptyList()))
            var calls = 0
            val repo =
                repository {
                    calls++
                    CatalogRefreshResult.Refreshed(parsedCatalog(), catalogFixtureJson())
                }

            val outcome = repo.refresh(credential)

            assertEquals(0, calls)
            assertEquals(CatalogRefreshOutcome.Unavailable(CatalogUnavailableReason.FEATURE_DISABLED), outcome)
            assertEquals("2026-12-19.1", repo.loadCached(credential)?.catalog?.catalogVersion)
        }

    @Test
    fun `a throwing fetch maps to unavailable network without replacing the cache`() =
        runBlocking {
            cache.save("conn-a", "https://a.example", parsedCatalog(), catalogFixtureJson(), 500L)
            val repo = repository { error("offline") }

            assertEquals(
                CatalogRefreshOutcome.Unavailable(CatalogUnavailableReason.NETWORK),
                repo.refresh(credential),
            )
            assertEquals("2026-12-19.1", repo.loadCached(credential)?.catalog?.catalogVersion)
        }

    @Test
    fun `no credential is not connected and never fetches`() =
        runBlocking {
            var calls = 0
            val repo =
                repository {
                    calls++
                    CatalogRefreshResult.Refreshed(parsedCatalog(), catalogFixtureJson())
                }

            assertEquals(CatalogRefreshOutcome.Unavailable(CatalogUnavailableReason.NOT_CONNECTED), repo.refresh(null))
            assertNull(repo.loadCached(null))
            assertEquals(0, calls)
        }

    @Test
    fun `clear drops the persisted overlay and stale follows the injected clock`() =
        runBlocking {
            cache.save("conn-a", "https://a.example", parsedCatalog(), catalogFixtureJson(), 1_000L)
            val fresh =
                repository(now = 1_000L + CATALOG_CACHE_TTL_MS) {
                    CatalogRefreshResult.Refreshed(parsedCatalog(), catalogFixtureJson())
                }
            val stale =
                repository(now = 1_000L + CATALOG_CACHE_TTL_MS + 1L) {
                    CatalogRefreshResult.Refreshed(parsedCatalog(), catalogFixtureJson())
                }

            assertTrue("exactly TTL old is still fresh", !fresh.isStale(1_000L))
            assertTrue("past TTL is stale", stale.isStale(1_000L))

            fresh.clear("conn-a")
            assertNull(fresh.loadCached(credential))
        }

    @Test
    fun `fresh cached overlay stays non-stale at the repository boundary`() =
        runBlocking {
            cache.save("conn-a", "https://a.example", parsedCatalog(), catalogFixtureJson(), 10_000L)
            val fresh =
                repository(now = 10_000L) {
                    CatalogRefreshResult.Refreshed(parsedCatalog(), catalogFixtureJson())
                }
            val cached = fresh.loadCached(credential)
            assertNotNull(cached)
            assertTrue(!fresh.isStale(cached!!.fetchedAtMs))
        }
}
