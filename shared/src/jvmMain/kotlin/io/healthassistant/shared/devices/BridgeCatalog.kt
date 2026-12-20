package io.healthassistant.shared.devices

import io.healthassistant.bridge.BridgeClient
import io.healthassistant.bridge.BridgeException
import io.healthassistant.shared.data.ServerFeature
import io.healthassistant.shared.data.ServerFeatureCache
import io.healthassistant.shared.data.isDisabled
import kotlinx.coroutines.CancellationException
import java.io.IOException

/**
 * Signed `GET /catalog` access over the shared bridge client.
 *
 * A server without the route, an old core's proxy answer (404/400), the
 * `BRIDGE_CATALOG_ENABLED` kill-switch or an absent `surface_flags.catalog`
 * all resolve to [CatalogRefreshResult.Unavailable] so the caller keeps the
 * bundled catalog silently. Malformed, oversize or server-error answers are
 * likewise unavailable; nothing here logs a token or response body.
 */
object BridgeCatalog {
    suspend fun fetch(client: BridgeClient): CatalogRefreshResult {
        if (ServerFeatureCache.get(client).isDisabled(ServerFeature.CATALOG)) {
            return CatalogRefreshResult.Unavailable(CatalogUnavailableReason.FEATURE_DISABLED)
        }
        val text =
            try {
                client.requestText("GET", "/catalog")
            } catch (error: CancellationException) {
                throw error
            } catch (error: BridgeException) {
                return CatalogRefreshResult.Unavailable(classify(error))
            } catch (error: IOException) {
                return CatalogRefreshResult.Unavailable(CatalogUnavailableReason.NETWORK)
            } catch (error: Exception) {
                return CatalogRefreshResult.Unavailable(CatalogUnavailableReason.NETWORK)
            }
        return try {
            CatalogRefreshResult.Refreshed(RemoteCatalogParser.parse(text), text)
        } catch (error: RemoteCatalogException) {
            CatalogRefreshResult.Unavailable(error.reason)
        }
    }

    private fun classify(error: BridgeException): CatalogUnavailableReason =
        when {
            error.code == "feature_disabled" -> CatalogUnavailableReason.FEATURE_DISABLED
            error.statusCode == 404 -> CatalogUnavailableReason.NOT_FOUND
            error.statusCode == 400 -> CatalogUnavailableReason.VALIDATION
            error.statusCode == 401 || error.statusCode == 403 -> CatalogUnavailableReason.NOT_PERMITTED
            error.statusCode == 503 || error.code == "catalog_unavailable" -> CatalogUnavailableReason.SERVER_UNAVAILABLE
            error.statusCode in 500..599 -> CatalogUnavailableReason.SERVER_UNAVAILABLE
            else -> CatalogUnavailableReason.VALIDATION
        }
}
