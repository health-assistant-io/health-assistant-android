package io.healthassistant.shared.data

import io.healthassistant.bridge.BridgeClient
import io.healthassistant.bridge.BridgeException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * `POST /search` over the bridge SDK — the query is in the signed body so the
 * access log never records it. The bridge enforces a three-character minimum
 * and scopes every hit to the bound patient. A document hit still needs the
 * document grant server-side; a missing grant is a named
 * [SearchGatewayResult.NotPermitted], not a silently smaller result.
 */
class BridgeSearchGateway(
    private val client: BridgeClient,
) : SearchGateway {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    override suspend fun search(
        q: String,
        types: List<String>?,
        limit: Int,
    ): SearchGatewayResult {
        if (disabled(ServerFeature.SEARCH)) return SearchGatewayResult.FeatureDisabled
        return try {
            val body =
                json
                    .encodeToString(JsonObject.serializer(), searchRequest(q, types, limit))
                    .encodeToByteArray()
            val text = client.requestText("POST", "/search", body)
            SearchGatewayResult.Results(json.decodeFromString(SearchResponse.serializer(), text).results)
        } catch (e: CancellationException) {
            throw e
        } catch (e: BridgeException) {
            when (surfaceAvailability(e.statusCode, e.code)) {
                SurfaceAvailability.DISABLED -> SearchGatewayResult.FeatureDisabled
                SurfaceAvailability.NOT_PERMITTED -> SearchGatewayResult.NotPermitted
                else -> SearchGatewayResult.Unavailable
            }
        } catch (e: Exception) {
            SearchGatewayResult.Unavailable
        }
    }

    private fun disabled(feature: ServerFeature): Boolean =
        ServerFeatureCache.get(client.integrationId).isDisabled(feature)

    /**
     * Probe the kill-switch without searching: a whitespace-only query is
     * rejected with `422 validation` by an enabled server and with
     * `404 feature_disabled` by a disabled one, so no record is ever read.
     */
    suspend fun probe(): SurfaceAvailability {
        if (disabled(ServerFeature.SEARCH)) return SurfaceAvailability.DISABLED
        return try {
            val body =
                json
                    .encodeToString(JsonObject.serializer(), searchRequest("   ", null, 1))
                    .encodeToByteArray()
            client.requestText("POST", "/search", body)
            SurfaceAvailability.ENABLED
        } catch (e: CancellationException) {
            throw e
        } catch (e: BridgeException) {
            surfaceAvailability(e.statusCode, e.code)
        } catch (e: Exception) {
            SurfaceAvailability.UNKNOWN
        }
    }
}
