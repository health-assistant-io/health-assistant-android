package io.healthassistant.shared.analytics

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
import java.net.URLEncoder

/** Outcome of a signed `GET /analytics/cgm` fetch. */
sealed interface CgmAnalyticsResult {
    data class Loaded(
        val analytics: CgmAnalytics,
    ) : CgmAnalyticsResult

    /** Old core, kill-switch off, forbidden or transient server trouble — silent. */
    data class Unavailable(
        val reason: CgmAnalyticsUnavailableReason,
    ) : CgmAnalyticsResult

    /** A server answered 2xx but the body was malformed or oversize. */
    data class Malformed(
        val reason: CgmAnalyticsUnavailableReason,
    ) : CgmAnalyticsResult
}

/**
 * Signed `GET /analytics/cgm` access over the shared bridge client.
 *
 * The `surface_flags.cgm_analytics` handshake flag off skips the request
 * entirely. An older server without `surface_flags` is still probed; a plain
 * 404/400/403, `feature_disabled`, a 429/408, a 5xx or a transport error
 * resolves to [CgmAnalyticsResult.Unavailable] so the screen keeps the raw
 * glucose curve silently. A malformed or oversize body is a typed
 * [CgmAnalyticsResult.Malformed].
 *
 * The response body is read with a 256 KiB cap: a `Content-Length` above the
 * cap is rejected before reading, and chunked/responseless bodies are read
 * through a bounded channel read (the same bounded reader as `BridgeCatalog`).
 * Error response bodies are bounded too. Nothing here logs a token, query
 * value or response body.
 */
object BridgeCgmAnalytics {
    private sealed interface BodyRead {
        data class Ok(val text: String) : BodyRead

        data object TooLarge : BodyRead
    }

    suspend fun fetch(
        client: BridgeClient,
        days: Int = 14,
        startDate: String? = null,
        endDate: String? = null,
        biomarkerCode: String? = null,
        timezone: String? = null,
        veryLow: Double? = null,
        low: Double? = null,
        high: Double? = null,
        veryHigh: Double? = null,
    ): CgmAnalyticsResult {
        if (ServerFeatureCache.get(client).isDisabled(ServerFeature.CGM_ANALYTICS)) {
            return CgmAnalyticsResult.Unavailable(CgmAnalyticsUnavailableReason.FEATURE_DISABLED)
        }
        val query =
            buildList {
                add("days=$days")
                startDate?.let { add("start_date=${encode(it)}") }
                endDate?.let { add("end_date=${encode(it)}") }
                biomarkerCode?.let { add("biomarker_code=${encode(it)}") }
                timezone?.let { add("timezone=${encode(it)}") }
                veryLow?.let { add("very_low=$it") }
                low?.let { add("low=$it") }
                high?.let { add("high=$it") }
                veryHigh?.let { add("very_high=$it") }
            }.joinToString("&")
        val response =
            try {
                client.request("GET", "/analytics/cgm?$query")
            } catch (error: CancellationException) {
                throw error
            } catch (error: BridgeException) {
                return CgmAnalyticsResult.Unavailable(classify(error))
            } catch (error: IOException) {
                return CgmAnalyticsResult.Unavailable(CgmAnalyticsUnavailableReason.NETWORK)
            } catch (error: Exception) {
                return CgmAnalyticsResult.Unavailable(CgmAnalyticsUnavailableReason.NETWORK)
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
            return CgmAnalyticsResult.Unavailable(classify(BridgeException.from(response.status.value, errorBody)))
        }
        val read =
            try {
                readCapped(response)
            } catch (error: CancellationException) {
                throw error
            } catch (error: IOException) {
                return CgmAnalyticsResult.Unavailable(CgmAnalyticsUnavailableReason.NETWORK)
            } catch (error: Exception) {
                return CgmAnalyticsResult.Unavailable(CgmAnalyticsUnavailableReason.NETWORK)
            }
        return when (read) {
            BodyRead.TooLarge -> CgmAnalyticsResult.Malformed(CgmAnalyticsUnavailableReason.TOO_LARGE)
            is BodyRead.Ok ->
                try {
                    CgmAnalyticsResult.Loaded(CgmAnalyticsParser.parse(read.text))
                } catch (error: CgmAnalyticsException) {
                    when (error.reason) {
                        CgmAnalyticsUnavailableReason.TOO_LARGE,
                        CgmAnalyticsUnavailableReason.MALFORMED,
                        -> CgmAnalyticsResult.Malformed(error.reason)
                        else -> CgmAnalyticsResult.Unavailable(error.reason)
                    }
                }
        }
    }

    private suspend fun readCapped(response: HttpResponse): BodyRead {
        val contentLength = response.headers[HttpHeaders.ContentLength]?.trim()?.toLongOrNull()
        if (contentLength != null && contentLength > CGM_ANALYTICS_MAX_BYTES) {
            runCatching { response.bodyAsChannel().cancel(null) }
            return BodyRead.TooLarge
        }
        val channel = response.bodyAsChannel()
        val bytes = channel.readBuffer((CGM_ANALYTICS_MAX_BYTES + 1).toLong()).readByteArray()
        if (bytes.size > CGM_ANALYTICS_MAX_BYTES) {
            runCatching { channel.cancel(null) }
            return BodyRead.TooLarge
        }
        return BodyRead.Ok(bytes.decodeToString())
    }

    private fun encode(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())

    private fun classify(error: BridgeException): CgmAnalyticsUnavailableReason =
        when {
            error.code == "feature_disabled" -> CgmAnalyticsUnavailableReason.FEATURE_DISABLED
            error.statusCode == 404 -> CgmAnalyticsUnavailableReason.NOT_FOUND
            error.statusCode == 400 -> CgmAnalyticsUnavailableReason.VALIDATION
            error.statusCode == 401 || error.statusCode == 403 -> CgmAnalyticsUnavailableReason.NOT_PERMITTED
            error.statusCode == 429 -> CgmAnalyticsUnavailableReason.RATE_LIMITED
            error.statusCode == 408 || error.statusCode in 500..599 ->
                CgmAnalyticsUnavailableReason.SERVER_UNAVAILABLE
            else -> CgmAnalyticsUnavailableReason.VALIDATION
        }
}
