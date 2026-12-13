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
 * Session cache of the last handshake, keyed by the whole connection identity
 * (base URL + integration id), so an entry can never answer for a different
 * server or a connection that was purged and re-onboarded.
 *
 * Refreshed on every app start and on a normal sync; a changed answer replaces
 * the entry, so a surface the operator turns on later appears without a
 * restart. The owner clears every entry for a connection on purge, disconnect
 * and re-onboarding ([clear]). An empty cache means "not reported" — callers
 * fall back to 404.
 */
object ServerFeatureCache {
    private data class Key(
        val baseUrl: String,
        val integrationId: String,
    )

    private val cache = ConcurrentHashMap<Key, ServerFeatures>()

    fun get(
        baseUrl: String,
        integrationId: String,
    ): ServerFeatures = cache[Key(baseUrl, integrationId)] ?: ServerFeatures.Unreported

    fun get(client: BridgeClient): ServerFeatures = get(client.baseUrl, client.integrationId)

    fun put(
        baseUrl: String,
        integrationId: String,
        features: ServerFeatures,
    ) {
        cache[Key(baseUrl, integrationId)] = features
    }

    fun put(
        client: BridgeClient,
        features: ServerFeatures,
    ) = put(client.baseUrl, client.integrationId, features)

    /** Forget every connection identity that carries [integrationId] (purge,
     *  disconnect, revocation, re-onboarding). */
    fun clear(integrationId: String) {
        cache.keys.removeAll { it.integrationId == integrationId }
    }

    /** Forget every cached handshake (tests, full sign-out). */
    fun clear() {
        cache.clear()
    }
}

/** True when the handshake explicitly switched [feature] off. */
fun ServerFeatures.isDisabled(feature: ServerFeature): Boolean = availability(feature) == SurfaceAvailability.DISABLED
