package io.healthassistant.shared.devices

import io.healthassistant.bridge.BridgeClient
import io.healthassistant.shared.data.ServerFeature
import io.healthassistant.shared.data.ServerFeatureCache
import io.healthassistant.shared.data.ServerFeatures
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class BridgeCatalogTest {
    private val connectionId = "test-integration"
    private val baseUrl = "http://test.local"
    private val catalogPath = "/api/v1/integrations/health_assistant_bridge/api/$connectionId/catalog"

    @Before
    @After
    fun clearCache() = ServerFeatureCache.clear()

    private fun client(engine: MockEngine) = BridgeClient(baseUrl, connectionId, client = HttpClient(engine))

    private fun json(body: String) = headersOf(HttpHeaders.ContentType, "application/json")

    private fun fixture(): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream("fixtures/catalog.json")) {
            "shared catalog fixture is missing"
        }.use { it.readBytes().decodeToString() }

    @Test
    fun `signed GET catalog returns the parsed overlay`() =
        runBlocking {
            var method: HttpMethod? = null
            var path: String? = null
            val engine =
                MockEngine { request ->
                    method = request.method
                    path = request.url.encodedPath
                    respond(fixture(), HttpStatusCode.OK, json(""))
                }
            val result = BridgeCatalog.fetch(client(engine))
            assertTrue(result is CatalogRefreshResult.Refreshed)
            val refreshed = result as CatalogRefreshResult.Refreshed
            assertEquals(HttpMethod.Get, method)
            assertEquals(catalogPath, path)
            assertEquals("2026-12-19.1", refreshed.catalog.catalogVersion)
            assertEquals("galaxy-watch", refreshed.catalog.devices.devices.single().id)
            assertTrue(refreshed.catalog.integrations.getValue("withings").enabled)
            assertEquals(fixture(), refreshed.rawJson)
        }

    @Test
    fun `feature_disabled 404 is typed unavailable`() =
        runBlocking {
            val engine =
                MockEngine {
                    respond(
                        """{"detail":{"code":"feature_disabled","message":"off"}}""",
                        HttpStatusCode.NotFound,
                        json(""),
                    )
                }
            assertEquals(
                CatalogRefreshResult.Unavailable(CatalogUnavailableReason.FEATURE_DISABLED),
                BridgeCatalog.fetch(client(engine)),
            )
        }

    @Test
    fun `old core 404 and 400 validation are typed unavailable`() =
        runBlocking {
            val absent =
                MockEngine {
                    respond("""{"detail":"Not Found"}""", HttpStatusCode.NotFound, json(""))
                }
            assertEquals(
                CatalogRefreshResult.Unavailable(CatalogUnavailableReason.NOT_FOUND),
                BridgeCatalog.fetch(client(absent)),
            )
            val validation =
                MockEngine {
                    respond(
                        """{"detail":{"code":"validation","message":"bad"}}""",
                        HttpStatusCode.BadRequest,
                        json(""),
                    )
                }
            assertEquals(
                CatalogRefreshResult.Unavailable(CatalogUnavailableReason.VALIDATION),
                BridgeCatalog.fetch(client(validation)),
            )
            val forbidden =
                MockEngine {
                    respond(
                        """{"detail":{"code":"forbidden","message":"no"}}""",
                        HttpStatusCode.Forbidden,
                        json(""),
                    )
                }
            assertEquals(
                CatalogRefreshResult.Unavailable(CatalogUnavailableReason.NOT_PERMITTED),
                BridgeCatalog.fetch(client(forbidden)),
            )
        }

    @Test
    fun `surface_flags catalog off skips the route request`() =
        runBlocking {
            ServerFeatureCache.put(baseUrl, connectionId, ServerFeatures.fromEnvelope(emptyList()))
            val requests = AtomicInteger()
            val engine =
                MockEngine {
                    requests.incrementAndGet()
                    error("disabled catalog route must not be requested")
                }
            assertEquals(
                CatalogRefreshResult.Unavailable(CatalogUnavailableReason.FEATURE_DISABLED),
                BridgeCatalog.fetch(client(engine)),
            )
            assertEquals(0, requests.get())
        }

    @Test
    fun `surface_flags catalog on allows the route`() =
        runBlocking {
            ServerFeatureCache.put(baseUrl, connectionId, ServerFeatures.fromEnvelope(listOf(ServerFeature.CATALOG.wireName)))
            val engine = MockEngine { respond(fixture(), HttpStatusCode.OK, json("")) }
            assertTrue(BridgeCatalog.fetch(client(engine)) is CatalogRefreshResult.Refreshed)
        }

    @Test
    fun `malformed and oversized bodies are typed unavailable`() =
        runBlocking {
            val malformed = MockEngine { respond("{not json", HttpStatusCode.OK, json("")) }
            assertEquals(
                CatalogRefreshResult.Unavailable(CatalogUnavailableReason.MALFORMED),
                BridgeCatalog.fetch(client(malformed)),
            )
            val oversize =
                MockEngine {
                    respond(" ".repeat(REMOTE_CATALOG_MAX_BYTES + 1), HttpStatusCode.OK, json(""))
                }
            assertEquals(
                CatalogRefreshResult.Unavailable(CatalogUnavailableReason.TOO_LARGE),
                BridgeCatalog.fetch(client(oversize)),
            )
        }
}
