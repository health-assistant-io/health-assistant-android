package io.healthassistant.shared.data

import io.healthassistant.bridge.BridgeClient
import kotlinx.coroutines.CancellationException
import java.util.concurrent.ConcurrentHashMap

/**
 * Resolves the whole kill-switch surface with one signed `GET /status`.
 *
 * A failure (offline, older server, malformed answer) resolves to
 * [ServerFeatures.Unreported] so the gateways keep their 404 fallback instead
 * of hiding a surface they cannot explain.
 */
class ServerFeatureProbe(
    private val client: BridgeClient,
) {
    suspend fun probe(): ServerFeatures =
        try {
            ServerFeatures.fromEnvelope(client.getStatus().surfaceFlags)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ServerFeatures.Unreported
        }
}

/**
 * Session cache of the last handshake, keyed by connection (integration id).
 *
 * Refreshed on every app start and on a normal sync; a changed answer replaces
 * the entry, so a surface the operator turns on later appears without a
 * restart. An empty cache means "not reported" — callers fall back to 404.
 */
object ServerFeatureCache {
    private val cache = ConcurrentHashMap<String, ServerFeatures>()

    fun get(connectionId: String): ServerFeatures = cache[connectionId] ?: ServerFeatures.Unreported

    fun put(
        connectionId: String,
        features: ServerFeatures,
    ) {
        cache[connectionId] = features
    }

    fun clear() {
        cache.clear()
    }
}

/** True when the handshake explicitly switched [feature] off. */
fun ServerFeatures.isDisabled(feature: ServerFeature): Boolean = availability(feature) == SurfaceAvailability.DISABLED
