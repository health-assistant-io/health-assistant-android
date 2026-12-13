package io.healthassistant.shared.data

import io.healthassistant.bridge.BridgeClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/**
 * One signed `GET /status` resolves the kill-switch surface; a route the
 * handshake reports off is never requested. A server that omits
 * `surface_flags` keeps the route's 404 `feature_disabled` fallback.
 */
class ServerFeatureProbeTest {
    private val connectionId = "test-integration"
    private val statusPath = "/api/v1/integrations/health_assistant_bridge/api/$connectionId/status"

    @Before
    @After
    fun clearCache() = ServerFeatureCache.clear()

    private fun client(engine: MockEngine) = BridgeClient("http://test.local", connectionId, client = HttpClient(engine))

    private fun json(body: String) = headersOf(HttpHeaders.ContentType, "application/json")

    @Test
    fun `every flag off makes no gated route request`() =
        runBlocking {
            val requests = AtomicInteger()
            val engine =
                MockEngine { request ->
                    if (request.url.encodedPath == statusPath) {
                        requests.incrementAndGet()
                        respond("""{"status":"active","surface_flags":[]}""", HttpStatusCode.OK, json(""))
                    } else {
                        error("gated route must not be requested: ${request.url}")
                    }
                }
            val client = client(engine)
            val features = ServerFeatureProbe(client).probe()
            ServerFeatureCache.put("http://test.local", connectionId, features)

            assertEquals(SurfaceAvailability.DISABLED, features.availability(ServerFeature.TIMELINE))
            assertEquals(SurfaceAvailability.DISABLED, features.availability(ServerFeature.SEARCH))
            assertEquals(SurfaceAvailability.DISABLED, features.availability(ServerFeature.SUMMARY))
            assertEquals(SurfaceAvailability.DISABLED, features.availability(ServerFeature.SHARE_LINKS))
            assertEquals(SurfaceAvailability.DISABLED, features.availability(ServerFeature.GRANTS))

            assertTrue(BridgeTimelineGateway(client).page(null, TimelineFilter(), 1) is TimelineGatewayResult.FeatureDisabled)
            assertTrue(BridgeSearchGateway(client).search("abc", null, 1) is SearchGatewayResult.FeatureDisabled)
            assertEquals(SurfaceAvailability.DISABLED, BridgeSearchGateway(client).probe())
            assertTrue(BridgeSummaryGateway(client).summary(null, null) is SummaryGatewayResult.FeatureDisabled)
            assertTrue(BridgeShareGateway(client).list() is ShareListResult.FeatureDisabled)
            assertTrue(
                BridgeShareGateway(client).create(7, SharePasscodeLength.SIX, null, null) is ShareCreateResult.FeatureDisabled,
            )
            assertTrue(BridgeShareGateway(client).pdfSummary(null) is SummaryPdfResult.FeatureDisabled)
            assertTrue(BridgeShareGateway(client).revoke("id") is ShareRevokeResult.FeatureDisabled)
            assertEquals("only the handshake reached the server", 1, requests.get())
        }

    @Test
    fun `summary on is enabled and its route is requested`() =
        runBlocking {
            val requests = AtomicInteger()
            val engine =
                MockEngine { request ->
                    requests.incrementAndGet()
                    if (request.url.encodedPath == statusPath) {
                        respond("""{"status":"active","surface_flags":["summary"]}""", HttpStatusCode.OK, json(""))
                    } else {
                        respond("""{}""", HttpStatusCode.OK, json(""))
                    }
                }
            val client = client(engine)
            val features = ServerFeatureProbe(client).probe()
            ServerFeatureCache.put("http://test.local", connectionId, features)

            assertEquals(SurfaceAvailability.ENABLED, features.availability(ServerFeature.SUMMARY))
            assertEquals(SurfaceAvailability.DISABLED, features.availability(ServerFeature.TIMELINE))
            BridgeSummaryGateway(client).summary(null, null)
            assertEquals("the enabled summary route is fetched", 2, requests.get())
        }

    @Test
    fun `a flag turning on between starts re-enables the surface`() =
        runBlocking {
            var call = 0
            val engine =
                MockEngine { request ->
                    if (request.url.encodedPath != statusPath) error("no route call expected")
                    call++
                    val flags = if (call == 1) "[]" else """["summary"]"""
                    respond("""{"status":"active","surface_flags":$flags}""", HttpStatusCode.OK, json(""))
                }
            val client = client(engine)

            val first = ServerFeatureProbe(client).probe()
            assertEquals(SurfaceAvailability.DISABLED, first.availability(ServerFeature.SUMMARY))

            val second = ServerFeatureProbe(client).probe()
            assertEquals(SurfaceAvailability.ENABLED, second.availability(ServerFeature.SUMMARY))
        }

    @Test
    fun `an older server without surface_flags keeps the 404 fallback`() =
        runBlocking {
            val engine =
                MockEngine { request ->
                    if (request.url.encodedPath == statusPath) {
                        respond(
                            """{"status":"active","bridge_features":["ai_assistant"]}""",
                            HttpStatusCode.OK,
                            json(""),
                        )
                    } else {
                        respond(
                            """{"detail":{"code":"feature_disabled","message":"off"}}""",
                            HttpStatusCode.NotFound,
                            json(""),
                        )
                    }
                }
            val client = client(engine)
            val features = ServerFeatureProbe(client).probe()
            ServerFeatureCache.put("http://test.local", connectionId, features)

            assertEquals("not reported is unknown, not disabled", SurfaceAvailability.UNKNOWN, features.availability(ServerFeature.TIMELINE))
            assertTrue(BridgeTimelineGateway(client).page(null, TimelineFilter(), 1) is TimelineGatewayResult.FeatureDisabled)
        }

    @Test
    fun `an unreported connection is unknown, an empty report is disabled`() {
        assertEquals(SurfaceAvailability.UNKNOWN, ServerFeatures.Unreported.availability(ServerFeature.TIMELINE))
        val empty = ServerFeatures.fromEnvelope(emptyList())
        assertEquals(SurfaceAvailability.DISABLED, empty.availability(ServerFeature.TIMELINE))
        val some = ServerFeatures.fromEnvelope(listOf("timeline", "grants"))
        assertEquals(SurfaceAvailability.ENABLED, some.availability(ServerFeature.TIMELINE))
        assertEquals(SurfaceAvailability.DISABLED, some.availability(ServerFeature.SEARCH))
    }

    @Test
    fun `a handshake never answers for another base url`() {
        ServerFeatureCache.put("http://old.local", connectionId, ServerFeatures.fromEnvelope(emptyList()))

        assertEquals(
            SurfaceAvailability.DISABLED,
            ServerFeatureCache.get("http://old.local", connectionId).availability(ServerFeature.TIMELINE),
        )
        assertEquals(
            "a different server is not described by the old connection's handshake",
            SurfaceAvailability.UNKNOWN,
            ServerFeatureCache.get("http://new.local", connectionId).availability(ServerFeature.TIMELINE),
        )
    }

    @Test
    fun `a purge forgets the connection and the re-onboarded answer is used`() {
        ServerFeatureCache.put("http://old.local", connectionId, ServerFeatures.fromEnvelope(emptyList()))

        ServerFeatureCache.clear(connectionId)

        assertEquals(
            SurfaceAvailability.UNKNOWN,
            ServerFeatureCache.get("http://old.local", connectionId).availability(ServerFeature.TIMELINE),
        )
        ServerFeatureCache.put("http://old.local", connectionId, ServerFeatures.fromEnvelope(listOf("timeline")))
        assertEquals(
            SurfaceAvailability.ENABLED,
            ServerFeatureCache.get("http://old.local", connectionId).availability(ServerFeature.TIMELINE),
        )
    }

    @Test
    fun `clearing one connection leaves another connection's handshake`() {
        ServerFeatureCache.put("http://a.local", "conn-a", ServerFeatures.fromEnvelope(emptyList()))
        ServerFeatureCache.put("http://b.local", "conn-b", ServerFeatures.fromEnvelope(emptyList()))

        ServerFeatureCache.clear("conn-a")

        assertEquals(
            SurfaceAvailability.UNKNOWN,
            ServerFeatureCache.get("http://a.local", "conn-a").availability(ServerFeature.TIMELINE),
        )
        assertEquals(
            SurfaceAvailability.DISABLED,
            ServerFeatureCache.get("http://b.local", "conn-b").availability(ServerFeature.TIMELINE),
        )
    }
}
