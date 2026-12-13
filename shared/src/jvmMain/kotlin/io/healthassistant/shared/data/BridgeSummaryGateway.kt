package io.healthassistant.shared.data

import io.healthassistant.bridge.BridgeClient
import io.healthassistant.bridge.BridgeException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * `POST /summary` over the bridge SDK. The anchor and locale travel in the
 * signed body, never the URL. `404 feature_disabled` is the operator's
 * kill-switch, `403` is a credential without `CLINICAL_READ`; both stay named
 * states instead of an empty document.
 */
class BridgeSummaryGateway(
    private val client: BridgeClient,
) : SummaryGateway {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = false }

    override suspend fun summary(
        since: String?,
        locale: String?,
    ): SummaryGatewayResult {
        if (disabled(ServerFeature.SUMMARY)) return SummaryGatewayResult.FeatureDisabled
        return try {
            val body = json.encodeToString(JsonObject.serializer(), summaryRequest(since, locale)).encodeToByteArray()
            val text = client.requestText("POST", "/summary", body)
            SummaryGatewayResult.Content(json.decodeFromString(SummaryPayload.serializer(), text))
        } catch (e: CancellationException) {
            throw e
        } catch (e: BridgeException) {
            when (surfaceAvailability(e.statusCode, e.code)) {
                SurfaceAvailability.DISABLED -> SummaryGatewayResult.FeatureDisabled
                SurfaceAvailability.NOT_PERMITTED -> SummaryGatewayResult.NotPermitted
                else -> SummaryGatewayResult.Unavailable(e.code)
            }
        } catch (e: Exception) {
            SummaryGatewayResult.Unavailable()
        }
    }

    private fun disabled(feature: ServerFeature): Boolean =
        ServerFeatureCache.get(client.integrationId).isDisabled(feature)

    /** One cheap probe used by the Records hub to decide whether the row exists. */
    suspend fun probe(): SurfaceAvailability =
        when (summary(since = null, locale = null)) {
            is SummaryGatewayResult.Content -> SurfaceAvailability.ENABLED
            SummaryGatewayResult.FeatureDisabled -> SurfaceAvailability.DISABLED
            SummaryGatewayResult.NotPermitted -> SurfaceAvailability.NOT_PERMITTED
            is SummaryGatewayResult.Unavailable -> SurfaceAvailability.UNKNOWN
        }
}
