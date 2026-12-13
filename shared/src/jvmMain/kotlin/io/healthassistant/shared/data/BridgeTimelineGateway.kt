package io.healthassistant.shared.data

import io.healthassistant.bridge.BridgeClient
import io.healthassistant.bridge.BridgeException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * `POST /timeline` over the bridge SDK. The cursor, type and date filters
 * travel in the signed JSON body, never the URL. Bridge errors collapse to the
 * [TimelineGatewayResult] vocabulary: `404 feature_disabled` means the
 * operator turned the route off and `403` means this credential may not read
 * it — both are named, neither is an empty page.
 */
class BridgeTimelineGateway(
    private val client: BridgeClient,
) : TimelineGateway {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    override suspend fun page(
        cursor: String?,
        filter: TimelineFilter,
        limit: Int,
    ): TimelineGatewayResult {
        if (disabled(ServerFeature.TIMELINE)) return TimelineGatewayResult.FeatureDisabled
        return try {
            val body =
                json
                    .encodeToString(JsonObject.serializer(), timelineRequest(cursor, filter, limit))
                    .encodeToByteArray()
            val text = client.requestText("POST", "/timeline", body)
            TimelineGatewayResult.Page(json.decodeFromString(TimelinePage.serializer(), text))
        } catch (e: CancellationException) {
            throw e
        } catch (e: BridgeException) {
            when (surfaceAvailability(e.statusCode, e.code)) {
                SurfaceAvailability.DISABLED -> TimelineGatewayResult.FeatureDisabled
                SurfaceAvailability.NOT_PERMITTED -> TimelineGatewayResult.NotPermitted
                else -> TimelineGatewayResult.Unavailable
            }
        } catch (e: Exception) {
            TimelineGatewayResult.Unavailable
        }
    }

    private fun disabled(feature: ServerFeature): Boolean =
        ServerFeatureCache.get(client.integrationId).isDisabled(feature)

    /** One cheap read used to decide whether the tab exists at all. */
    suspend fun probe(): SurfaceAvailability =
        when (page(cursor = null, filter = TimelineFilter(), limit = 1)) {
            is TimelineGatewayResult.Page -> SurfaceAvailability.ENABLED
            TimelineGatewayResult.FeatureDisabled -> SurfaceAvailability.DISABLED
            TimelineGatewayResult.NotPermitted -> SurfaceAvailability.NOT_PERMITTED
            TimelineGatewayResult.Unavailable -> SurfaceAvailability.UNKNOWN
        }
}
