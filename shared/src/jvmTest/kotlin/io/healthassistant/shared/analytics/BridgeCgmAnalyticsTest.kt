package io.healthassistant.shared.analytics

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
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class BridgeCgmAnalyticsTest {
    private val connectionId = "test-integration"
    private val baseUrl = "http://test.local"

    @Before
    @After
    fun clearCache() = ServerFeatureCache.clear()

    private fun client(engine: MockEngine) = BridgeClient(baseUrl, connectionId, client = HttpClient(engine))

    private fun json(body: String) = headersOf(HttpHeaders.ContentType, "application/json")

    private fun fixture(): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream("fixtures/cgm_analytics.json")) {
            "shared cgm analytics fixture is missing"
        }.use { it.readBytes().decodeToString() }

    @Test
    fun `signed GET analytics cgm encodes query params and returns the payload`() =
        runBlocking {
            var method: HttpMethod? = null
            var path: String? = null
            var url: String? = null
            val engine =
                MockEngine { request ->
                    method = request.method
                    path = request.url.encodedPath
                    url = request.url.toString()
                    respond(fixture(), HttpStatusCode.OK, json(""))
                }
            val result =
                BridgeCgmAnalytics.fetch(
                    client(engine),
                    days = 30,
                    biomarkerCode = "2339-0",
                    timezone = "Europe/Athens",
                )
            assertTrue(result is CgmAnalyticsResult.Loaded)
            assertEquals(HttpMethod.Get, method)
            assertEquals(
                "/api/v1/integrations/health_assistant_bridge/api/$connectionId/analytics/cgm",
                path,
            )
            val requestUrl = url!!
            assertTrue(requestUrl.contains("days=30"))
            assertTrue(requestUrl.contains("biomarker_code=2339-0"))
            assertTrue(requestUrl.contains("timezone=Europe%2FAthens"))
            assertEquals(72.5, (result as CgmAnalyticsResult.Loaded).analytics.metrics!!.timeInRange.percent, 0.0)
        }

    @Test
    fun `unreported old core is probed and 404_400_403 are silently unavailable`() =
        runBlocking {
            val absent =
                MockEngine {
                    respond("""{"detail":"Not Found"}""", HttpStatusCode.NotFound, json(""))
                }
            assertEquals(
                CgmAnalyticsResult.Unavailable(CgmAnalyticsUnavailableReason.NOT_FOUND),
                BridgeCgmAnalytics.fetch(client(absent)),
            )
            val validation =
                MockEngine {
                    respond(
                        """{"detail":{"code":"cgm_invalid_window","message":"bad"}}""",
                        HttpStatusCode.BadRequest,
                        json(""),
                    )
                }
            assertEquals(
                CgmAnalyticsResult.Unavailable(CgmAnalyticsUnavailableReason.VALIDATION),
                BridgeCgmAnalytics.fetch(client(validation)),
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
                CgmAnalyticsResult.Unavailable(CgmAnalyticsUnavailableReason.NOT_PERMITTED),
                BridgeCgmAnalytics.fetch(client(forbidden)),
            )
        }

    @Test
    fun `surface_flags cgm_analytics off skips the route request`() =
        runBlocking {
            ServerFeatureCache.put(baseUrl, connectionId, ServerFeatures.fromEnvelope(emptyList()))
            val requests = AtomicInteger()
            val engine =
                MockEngine {
                    requests.incrementAndGet()
                    error("disabled analytics route must not be requested")
                }
            assertEquals(
                CgmAnalyticsResult.Unavailable(CgmAnalyticsUnavailableReason.FEATURE_DISABLED),
                BridgeCgmAnalytics.fetch(client(engine)),
            )
            assertEquals(0, requests.get())
        }

    @Test
    fun `surface_flags cgm_analytics on allows the route`() =
        runBlocking {
            ServerFeatureCache.put(
                baseUrl,
                connectionId,
                ServerFeatures.fromEnvelope(listOf(ServerFeature.CGM_ANALYTICS.wireName)),
            )
            val engine = MockEngine { respond(fixture(), HttpStatusCode.OK, json("")) }
            assertTrue(BridgeCgmAnalytics.fetch(client(engine)) is CgmAnalyticsResult.Loaded)
        }

    @Test
    fun `feature_disabled typed 404 is unavailable`() =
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
                CgmAnalyticsResult.Unavailable(CgmAnalyticsUnavailableReason.FEATURE_DISABLED),
                BridgeCgmAnalytics.fetch(client(engine)),
            )
        }

    @Test
    fun `server error and transient statuses are unavailable`() =
        runBlocking {
            val engine =
                MockEngine {
                    respond("""{"detail":"boom"}""", HttpStatusCode.InternalServerError, json(""))
                }
            assertEquals(
                CgmAnalyticsResult.Unavailable(CgmAnalyticsUnavailableReason.SERVER_UNAVAILABLE),
                BridgeCgmAnalytics.fetch(client(engine)),
            )
            val rateLimited =
                MockEngine {
                    respond("""{"detail":"slow down"}""", HttpStatusCode.TooManyRequests, json(""))
                }
            assertEquals(
                CgmAnalyticsResult.Unavailable(CgmAnalyticsUnavailableReason.RATE_LIMITED),
                BridgeCgmAnalytics.fetch(client(rateLimited)),
            )
            val timeout =
                MockEngine {
                    respond("""{"detail":"timeout"}""", HttpStatusCode.RequestTimeout, json(""))
                }
            assertEquals(
                CgmAnalyticsResult.Unavailable(CgmAnalyticsUnavailableReason.SERVER_UNAVAILABLE),
                BridgeCgmAnalytics.fetch(client(timeout)),
            )
        }

    @Test
    fun `oversized bodies are rejected by content length and bounded channel read`() =
        runBlocking {
            val precheck =
                MockEngine {
                    respond(
                        content = ByteReadChannel(" ".repeat(CGM_ANALYTICS_MAX_BYTES + 1)),
                        status = HttpStatusCode.OK,
                        headers =
                            headersOf(
                                HttpHeaders.ContentType to listOf("application/json"),
                                HttpHeaders.ContentLength to listOf((CGM_ANALYTICS_MAX_BYTES + 1).toString()),
                            ),
                    )
                }
            assertEquals(
                CgmAnalyticsResult.Malformed(CgmAnalyticsUnavailableReason.TOO_LARGE),
                BridgeCgmAnalytics.fetch(client(precheck)),
            )
            val streamed =
                MockEngine {
                    respond(
                        content = ByteReadChannel(" ".repeat(CGM_ANALYTICS_MAX_BYTES * 4)),
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            assertEquals(
                CgmAnalyticsResult.Malformed(CgmAnalyticsUnavailableReason.TOO_LARGE),
                BridgeCgmAnalytics.fetch(client(streamed)),
            )
            val oversizedError =
                MockEngine {
                    respond(
                        content = ByteReadChannel(" ".repeat(CGM_ANALYTICS_MAX_BYTES * 4)),
                        status = HttpStatusCode.TooManyRequests,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            assertEquals(
                CgmAnalyticsResult.Unavailable(CgmAnalyticsUnavailableReason.RATE_LIMITED),
                BridgeCgmAnalytics.fetch(client(oversizedError)),
            )
        }

    @Test
    fun `malformed and oversized bodies are typed malformed`() =
        runBlocking {
            val malformed = MockEngine { respond("{not json", HttpStatusCode.OK, json("")) }
            assertEquals(
                CgmAnalyticsResult.Malformed(CgmAnalyticsUnavailableReason.MALFORMED),
                BridgeCgmAnalytics.fetch(client(malformed)),
            )
            val oversize =
                MockEngine {
                    respond(" ".repeat(CGM_ANALYTICS_MAX_BYTES + 1), HttpStatusCode.OK, json(""))
                }
            assertEquals(
                CgmAnalyticsResult.Malformed(CgmAnalyticsUnavailableReason.TOO_LARGE),
                BridgeCgmAnalytics.fetch(client(oversize)),
            )
        }

    @Test
    fun `missing top-level fields and unsupported schema version are typed malformed`() =
        runBlocking {
            val missingField =
                MockEngine {
                    respond(
                        """{"schemaVersion":1,"unit":"mg/dL"}""",
                        HttpStatusCode.OK,
                        json(""),
                    )
                }
            assertEquals(
                CgmAnalyticsResult.Malformed(CgmAnalyticsUnavailableReason.MALFORMED),
                BridgeCgmAnalytics.fetch(client(missingField)),
            )
            val unsupportedSchema =
                MockEngine {
                    respond(
                        fixture().replace("\"schemaVersion\": 1", "\"schemaVersion\": 2"),
                        HttpStatusCode.OK,
                        json(""),
                    )
                }
            assertEquals(
                CgmAnalyticsResult.Malformed(CgmAnalyticsUnavailableReason.MALFORMED),
                BridgeCgmAnalytics.fetch(client(unsupportedSchema)),
            )
        }
}
