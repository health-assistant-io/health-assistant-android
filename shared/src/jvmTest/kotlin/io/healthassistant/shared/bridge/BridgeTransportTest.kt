package io.healthassistant.shared.bridge

import io.healthassistant.bridge.BridgeClient
import io.healthassistant.bridge.BridgeException
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/**
 * The bridge transport governor against a real `BridgeClient` + `MockEngine`:
 *
 * - a 429 with `Retry-After: 5` becomes exactly one retry, dispatched after
 *   five virtual seconds — never four immediate attempts;
 * - two concurrent identical GETs reach the server once;
 * - a non-429 error is unchanged (one dispatch, no gate, the same exception);
 * - the cold-start bucket admits a burst and then meters.
 */
class BridgeTransportTest {
    private class FakeTiming {
        var nowMs = 0L
        val waits = mutableListOf<Long>()

        fun clock(): Long = nowMs

        @Suppress("UNUSED_PARAMETER")
        suspend fun sleep(ms: Long) {
            waits += ms
            nowMs += ms
        }
    }

    private fun client(
        timing: FakeTiming,
        engine: MockEngine,
    ): Pair<BridgeClient, BridgeThrottle> {
        val throttle = BridgeThrottle(timing::clock, timing::sleep, Random(7))
        return BridgeClient(
            "http://test.local",
            "integration",
            apiSecret = null,
            client = HttpClient(ThrottledEngine(engine, throttle)),
        ) to throttle
    }

    @Test
    fun `a 429 with retry after 5 schedules one retry after five seconds`() =
        runBlocking {
            val timing = FakeTiming()
            val calls = AtomicInteger()
            val engine =
                MockEngine {
                    if (calls.incrementAndGet() == 1) {
                        respond(
                            content = "{\"detail\":\"rate limited\"}",
                            status = HttpStatusCode.TooManyRequests,
                            headers = headersOf(HttpHeaders.RetryAfter, "5"),
                        )
                    } else {
                        respond(content = "ok", status = HttpStatusCode.OK)
                    }
                }
            val (client, throttle) = client(timing, engine)

            assertEquals("ok", client.requestText("GET", "/observations/latest"))

            assertEquals("exactly one retry", 2, calls.get())
            assertEquals("one wait, the header value", listOf(5_000L), timing.waits)
            assertTrue(throttle.rateLimitedUntil.value >= 5_000L)
        }

    @Test
    fun `two concurrent identical GETs produce one request`() =
        runBlocking {
            val timing = FakeTiming()
            val calls = AtomicInteger()
            val engine =
                MockEngine {
                    calls.incrementAndGet()
                    delay(100)
                    respond(content = "ok", status = HttpStatusCode.OK)
                }
            val (client, _) = client(timing, engine)

            coroutineScope {
                val results =
                    listOf(
                        async { client.requestText("GET", "/observations/latest?limit=50") },
                        async { client.requestText("GET", "/observations/latest?limit=50") },
                    ).awaitAll()
                assertEquals(listOf("ok", "ok"), results)
            }

            assertEquals(1, calls.get())
        }

    @Test
    fun `a non-429 error path is unchanged`() =
        runBlocking {
            val timing = FakeTiming()
            val calls = AtomicInteger()
            val engine =
                MockEngine {
                    calls.incrementAndGet()
                    respond(content = "{\"detail\":\"bad\"}", status = HttpStatusCode.BadRequest)
                }
            val (client, throttle) = client(timing, engine)

            try {
                client.requestText("GET", "/observations/latest")
                fail("expected a BridgeException")
            } catch (e: BridgeException) {
                assertEquals(400, e.statusCode)
            }

            assertEquals("no retry", 1, calls.get())
            assertTrue("no gate wait", timing.waits.isEmpty())
            assertFalse(throttle.isRateLimited())
        }

    @Test
    fun `cold start admits a burst then meters reads`() =
        runBlocking {
            val timing = FakeTiming()
            val throttle = BridgeThrottle(timing::clock, timing::sleep, Random(7))

            repeat(BridgeThrottle.BURST) { throttle.admitRead() }
            assertTrue("the burst is free", timing.waits.isEmpty())

            throttle.admitRead()
            assertEquals(1, timing.waits.size)
            assertEquals("one refill second", 1_000.0, timing.waits.single().toDouble(), 50.0)
        }

    @Test
    fun `writes bypass the read budget`() =
        runBlocking {
            val timing = FakeTiming()
            val calls = AtomicInteger()
            val engine =
                MockEngine {
                    calls.incrementAndGet()
                    respond(content = "ok", status = HttpStatusCode.OK)
                }
            val (client, _) = client(timing, engine)

            client.requestText("POST", "/notifications/register-device")
            client.requestText("POST", "/notifications/register-device")

            assertEquals(2, calls.get())
            assertTrue(timing.waits.isEmpty())
        }
}
