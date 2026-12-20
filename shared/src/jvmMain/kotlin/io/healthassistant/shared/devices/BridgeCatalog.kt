package io.healthassistant.shared.devices

import io.healthassistant.bridge.BridgeClient
import io.healthassistant.bridge.BridgeException
import io.healthassistant.shared.data.ServerFeature
import io.healthassistant.shared.data.ServerFeatureCache
import io.healthassistant.shared.data.isDisabled
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.readBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.io.readByteArray
import java.io.IOException

/**
 * Signed `GET /catalog` access over the shared bridge client.
 *
 * A server without the route, an old core's proxy answer (404/400), the
 * `BRIDGE_CATALOG_ENABLED` kill-switch or an absent `surface_flags.catalog`
 * all resolve to [CatalogRefreshResult.Unavailable] so the caller keeps the
 * bundled catalog silently. Malformed, oversize or server-error answers are
 * likewise unavailable; nothing here logs a token or response body.
 *
 * The response body is read with a 256 KiB cap: a `Content-Length` above the
 * cap is rejected before reading, and chunked/responseless bodies are read
 * through a bounded channel read. The server-side 256 KiB cap and the signed
 * (HMAC) transport remain the primary defence; the client cap stops the app
 * from buffering an oversize or hostile body.
 */
object BridgeCatalog {
    private sealed interface BodyRead {
        data class Ok(val text: String) : BodyRead

        data object TooLarge : BodyRead
    }

    suspend fun fetch(client: BridgeClient): CatalogRefreshResult {
        if (ServerFeatureCache.get(client).isDisabled(ServerFeature.CATALOG)) {
            return CatalogRefreshResult.Unavailable(CatalogUnavailableReason.FEATURE_DISABLED)
        }
        val response =
            try {
                client.request("GET", "/catalog")
            } catch (error: CancellationException) {
                throw error
            } catch (error: BridgeException) {
                return CatalogRefreshResult.Unavailable(classify(error))
            } catch (error: IOException) {
                return CatalogRefreshResult.Unavailable(CatalogUnavailableReason.NETWORK)
            } catch (error: Exception) {
                return CatalogRefreshResult.Unavailable(CatalogUnavailableReason.NETWORK)
            }
        if (response.status.value !in 200..299) {
            val errorBody =
                try {
                    when (val read = readCapped(response)) {
                        is BodyRead.Ok -> read.text
                        BodyRead.TooLarge -> ""
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    ""
                }
            return CatalogRefreshResult.Unavailable(classify(BridgeException.from(response.status.value, errorBody)))
        }
        val read =
            try {
                readCapped(response)
            } catch (error: CancellationException) {
                throw error
            } catch (error: IOException) {
                return CatalogRefreshResult.Unavailable(CatalogUnavailableReason.NETWORK)
            } catch (error: Exception) {
                return CatalogRefreshResult.Unavailable(CatalogUnavailableReason.NETWORK)
            }
        return when (read) {
            BodyRead.TooLarge -> CatalogRefreshResult.Unavailable(CatalogUnavailableReason.TOO_LARGE)
            is BodyRead.Ok ->
                try {
                    CatalogRefreshResult.Refreshed(RemoteCatalogParser.parse(read.text), read.text)
                } catch (error: RemoteCatalogException) {
                    CatalogRefreshResult.Unavailable(error.reason)
                }
        }
    }

    private suspend fun readCapped(response: HttpResponse): BodyRead {
        val contentLength = response.headers[HttpHeaders.ContentLength]?.trim()?.toLongOrNull()
        if (contentLength != null && contentLength > REMOTE_CATALOG_MAX_BYTES) {
            runCatching { response.bodyAsChannel().cancel(null) }
            return BodyRead.TooLarge
        }
        val channel = response.bodyAsChannel()
        val bytes = channel.readBuffer((REMOTE_CATALOG_MAX_BYTES + 1).toLong()).readByteArray()
        if (bytes.size > REMOTE_CATALOG_MAX_BYTES) {
            runCatching { channel.cancel(null) }
            return BodyRead.TooLarge
        }
        return BodyRead.Ok(bytes.decodeToString())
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
