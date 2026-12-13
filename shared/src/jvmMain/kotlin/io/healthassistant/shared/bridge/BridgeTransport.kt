package io.healthassistant.shared.bridge

import io.healthassistant.bridge.BridgeClient
import io.healthassistant.shared.onboarding.CleartextDecision
import io.healthassistant.shared.onboarding.CleartextNotAllowedException
import io.healthassistant.shared.onboarding.TransportPolicy
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpProtocolVersion
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.util.date.GMTDate
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.toByteArray
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * Process-wide request governor for one bridge connection.
 *
 * The bridge allows 60 requests per minute per integration. Three behaviours
 * keep a burst of screens (and the SDK's own retry loop) from turning that
 * limit into a storm:
 *
 * 1. **Honour `Retry-After`.** A 429 moves a shared gate to
 *    `now + Retry-After` (or exponential backoff with jitter when the header
 *    is absent). Every later request waits for the gate before it reaches the
 *    network, so the SDK's immediate retry becomes a retry after the window.
 * 2. **Coalesce identical reads.** Requests with the same method, path and
 *    parameters share one in-flight call and one response.
 * 3. **Budget the cold start.** Reads are admitted through a token bucket
 *    (burst [BURST], refill [REFILL_PER_SECOND]/s) so launching the app never
 *    fires every screen's read at once. Writes bypass the bucket.
 *
 * Timing is injectable so JVM tests run on a virtual clock.
 */
class BridgeThrottle(
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val sleeper: suspend (Long) -> Unit = { delay(it) },
    private val random: Random = Random.Default,
) {
    private val mutex = Mutex()
    private var gateUntilMs: Long = 0L
    private var consecutiveRateLimits: Int = 0
    private var tokens: Double = BURST.toDouble()
    private var lastRefillAtMs: Long = clock()
    private val inFlight = mutableMapOf<String, CompletableDeferred<BufferedResponse>>()
    private val _rateLimitedUntil = MutableStateFlow(0L)

    /** Earliest epoch-ms at which a rate-limited read may be retried; 0 when
     *  the connection has never been limited (or the window has passed). */
    val rateLimitedUntil: StateFlow<Long> = _rateLimitedUntil.asStateFlow()

    fun nowMillis(): Long = clock()

    fun isRateLimited(): Boolean = _rateLimitedUntil.value > clock()

    /** Wait until the shared rate-limit gate opens. Safe to call for every
     *  request class: it is a no-op unless the server answered 429. */
    suspend fun awaitGate() {
        while (true) {
            val waitMs = mutex.withLock { gateUntilMs - clock() }
            if (waitMs <= 0L) return
            sleeper(min(waitMs, MAX_GATE_SLEEP_MS))
        }
    }

    /** Take one read token, sleeping until the bucket refills when empty. */
    suspend fun admitRead() {
        while (true) {
            val waitMs =
                mutex.withLock {
                    val now = clock()
                    val elapsed = (now - lastRefillAtMs).coerceAtLeast(0L)
                    if (elapsed > 0L) {
                        tokens = min(BURST.toDouble(), tokens + elapsed / 1000.0 * REFILL_PER_SECOND)
                        lastRefillAtMs = now
                    }
                    if (tokens >= 1.0) {
                        tokens -= 1.0
                        0L
                    } else {
                        (((1.0 - tokens) / REFILL_PER_SECOND) * 1000.0).toLong().coerceAtLeast(1L)
                    }
                }
            if (waitMs <= 0L) return
            sleeper(waitMs)
        }
    }

    /** Record a dispatch outcome: a 429 closes the gate for `Retry-After`
     *  (or a jittered exponential default); a success resets the escalation. */
    suspend fun onResponse(
        statusCode: Int,
        headers: io.ktor.http.Headers,
    ) = mutex.withLock {
        when {
            statusCode == 429 -> {
                consecutiveRateLimits = min(consecutiveRateLimits + 1, MAX_EXPONENT)
                val waitMs = retryAfterMillis(headers) ?: defaultBackoffMillis(consecutiveRateLimits)
                val until = clock() + waitMs
                gateUntilMs = max(gateUntilMs, until)
                _rateLimitedUntil.value = gateUntilMs
            }
            statusCode in 200..299 -> consecutiveRateLimits = 0
        }
    }

    /** Single-flight read: the first caller dispatches, identical callers
     *  await the same result. A null [key] bypasses coalescing (writes). */
    internal suspend fun coalesce(
        key: String?,
        dispatch: suspend () -> BufferedResponse,
    ): BufferedResponse {
        if (key == null) return dispatch()
        while (true) {
            val (slot, leader) =
                mutex.withLock {
                    val existing = inFlight[key]
                    if (existing != null) {
                        existing to false
                    } else {
                        CompletableDeferred<BufferedResponse>().also { inFlight[key] = it } to true
                    }
                }
            if (leader) {
                try {
                    val result = dispatch()
                    slot.complete(result)
                    return result
                } catch (e: CancellationException) {
                    slot.completeExceptionally(e)
                    throw e
                } catch (e: Throwable) {
                    slot.completeExceptionally(e)
                    throw e
                } finally {
                    mutex.withLock { if (inFlight[key] === slot) inFlight.remove(key) }
                }
            }
            try {
                return slot.await()
            } catch (e: CancellationException) {
                throw e
            }
        }
    }

    private fun retryAfterMillis(headers: io.ktor.http.Headers): Long? {
        val raw = headers[HttpHeaders.RetryAfter]?.trim() ?: return null
        val seconds = raw.toLongOrNull() ?: return null
        return (seconds * 1000L).coerceIn(0L, MAX_RETRY_AFTER_MS)
    }

    private fun defaultBackoffMillis(consecutive: Int): Long {
        val exponent = min(consecutive - 1, MAX_EXPONENT - 1)
        val base = min(1_000L shl exponent, MAX_DEFAULT_BACKOFF_MS)
        return base + random.nextLong(0L, JITTER_MS + 1L)
    }

    companion object {
        /** Reads admitted in one burst before the bucket starts metering. */
        const val BURST: Int = 5

        /** Sustained read rate — the bridge budget (60/min) expressed per second. */
        const val REFILL_PER_SECOND: Double = 1.0

        private const val MAX_EXPONENT = 5
        private const val JITTER_MS = 250L
        private const val MAX_DEFAULT_BACKOFF_MS = 30_000L
        private const val MAX_RETRY_AFTER_MS = 15 * 60_000L
        private const val MAX_GATE_SLEEP_MS = 10_000L
        private val READ_POST_PATHS = setOf("timeline", "search", "summary")
    }

    internal fun isReadPost(data: HttpRequestData): Boolean =
        data.method == HttpMethod.Post && data.url.encodedPath.substringAfterLast('/') in READ_POST_PATHS
}

/** A response captured so it can be replayed to every coalesced caller. */
internal class BufferedResponse(
    val statusCode: HttpStatusCode,
    val requestTime: GMTDate,
    val headers: io.ktor.http.Headers,
    val version: HttpProtocolVersion,
    val callContext: kotlin.coroutines.CoroutineContext,
    val bytes: ByteArray,
) {
    fun toHttpResponseData(): HttpResponseData =
        HttpResponseData(
            statusCode,
            requestTime,
            headers,
            version,
            ByteReadChannel(bytes),
            callContext.minusKey(kotlinx.coroutines.Job) + kotlinx.coroutines.Job(),
        )
}

/**
 * An [HttpClientEngine] that routes every dispatch through a shared
 * [BridgeThrottle]: reads are coalesced and budgeted, every request waits for
 * the `Retry-After` gate, and 429s extend it.
 */
@OptIn(io.ktor.utils.io.InternalAPI::class)
class ThrottledEngine(
    private val delegate: HttpClientEngine,
    private val throttle: BridgeThrottle = BridgeThrottle(),
) : HttpClientEngine {
    override val config get() = delegate.config
    override val dispatcher get() = delegate.dispatcher
    override val coroutineContext get() = delegate.coroutineContext
    override val supportedCapabilities get() = delegate.supportedCapabilities

    override suspend fun execute(data: HttpRequestData): HttpResponseData {
        val key = coalesceKey(data)
        if (key == null) {
            throttle.awaitGate()
            val response = delegate.execute(data)
            throttle.onResponse(response.statusCode.value, response.headers)
            return response
        }
        val buffered =
            throttle.coalesce(key) {
                throttle.admitRead()
                throttle.awaitGate()
                val response = delegate.execute(data)
                val bytes = (response.body as ByteReadChannel).toByteArray()
                BufferedResponse(
                    statusCode = response.statusCode,
                    requestTime = response.requestTime,
                    headers = response.headers,
                    version = response.version,
                    callContext = response.callContext,
                    bytes = bytes,
                ).also { throttle.onResponse(it.statusCode.value, it.headers) }
            }
        return buffered.toHttpResponseData()
    }

    override fun close() = delegate.close()

    private fun coalesceKey(data: HttpRequestData): String? =
        when {
            data.method == HttpMethod.Get -> "GET ${data.url}"
            throttle.isReadPost(data) -> {
                val body = data.body as? OutgoingContent.ByteArrayContent ?: return null
                "POST ${data.url} ${body.bytes().contentHashCode()}"
            }
            else -> null
        }
}

/**
 * The single place every bridge client the app opens is built. One
 * [HttpClient] (and [BridgeThrottle]) is shared per `baseUrl` + integration,
 * so the cold-start budget, the `Retry-After` gate and read coalescing hold
 * across screens, workers and throwaway probes alike.
 */
object BridgeClients {
    private val endpoints = ConcurrentHashMap<String, Endpoint>()

    fun throttle(
        baseUrl: String,
        integrationId: String,
    ): BridgeThrottle = endpoint(baseUrl, integrationId).throttle

    fun create(
        baseUrl: String,
        integrationId: String,
        apiSecret: String?,
        allowCleartext: Boolean = false,
    ): BridgeClient {
        val decision = TransportPolicy.decision(baseUrl, allowCleartext)
        if (decision != CleartextDecision.Allowed) {
            throw CleartextNotAllowedException(baseUrl, decision)
        }
        val endpoint = endpoint(baseUrl, integrationId)
        return BridgeClient(baseUrl, integrationId, apiSecret, client = endpoint.http)
    }

    /** Test seam: build a client over a supplied engine (e.g. `MockEngine`). */
    fun create(
        baseUrl: String,
        integrationId: String,
        apiSecret: String?,
        engine: HttpClientEngine,
        throttle: BridgeThrottle,
    ): BridgeClient = BridgeClient(baseUrl, integrationId, apiSecret, client = HttpClient(ThrottledEngine(engine, throttle)))

    private fun endpoint(
        baseUrl: String,
        integrationId: String,
    ): Endpoint =
        endpoints.computeIfAbsent("$baseUrl|$integrationId") {
            val throttle = BridgeThrottle()
            val http =
                HttpClient(ThrottledEngine(CIO.create { }, throttle)) {
                    install(HttpTimeout) {
                        // Long enough that a `Retry-After` wait (bridge windows
                        // are ~60 s) finishes inside one attempt instead of
                        // timing out and re-burning the SDK's retry budget.
                        requestTimeoutMillis = 90_000
                        connectTimeoutMillis = 10_000
                    }
                }
            Endpoint(throttle, http)
        }

    private class Endpoint(
        val throttle: BridgeThrottle,
        val http: HttpClient,
    )
}
