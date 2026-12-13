package io.healthassistant.android.data

import android.util.Log
import io.healthassistant.bridge.BridgeClient
import io.healthassistant.bridge.BridgeStatus
import io.healthassistant.shared.bridge.BridgeClients
import io.healthassistant.shared.data.PublicConfig
import io.healthassistant.shared.onboarding.ConnectFailureClassifier
import io.healthassistant.shared.onboarding.ConnectFailureReason
import io.healthassistant.shared.onboarding.ConnectionCredential
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json

/** The result of a successful connect probe: a ready [client] plus the
 *  [credential] enriched with the server-resolved frontend/PWA origin. */
data class ConnectionProbe(
    val client: BridgeClient,
    val credential: ConnectionCredential,
)

/** A failed connect probe carrying the user-facing [reason]. The raw
 *  exception is kept as `cause` for the log, never for display. */
class ConnectFailureException(
    val reason: ConnectFailureReason,
    cause: Throwable? = null,
) : Exception(reason.name, cause)

/**
 * Probes `GET /status` (never signed — the connectivity + SDK-discovery probe)
 * with the supplied credential. The status response carries the server's
 * **frontend/PWA origin** (`frontend_base_url`), resolved the same way as
 * `GET /config/public`. The app reads it over the same ktor connection it
 * already uses — no second network stack (a raw `HttpURLConnection` would be
 * blocked by Android's cleartext policy on API 28+ even though ktor reaches the
 * same host). The advertised origin may be loopback; it is rewritten to the
 * connection's reachable host, keeping the frontend port.
 *
 * The probe classifies every failure into a [ConnectFailureReason] (cleartext,
 * untrusted certificate, unreachable, rejected secret, server error) so the
 * screen can say what to do; a cleartext `http://` base URL is refused before
 * a client is built. The whole attempt is bounded by [PROBE_TIMEOUT_MS], so
 * "Connecting…" can never hang on the SDK's own retry budget.
 */
class ConnectionRepository {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun probe(credential: ConnectionCredential): Result<ConnectionProbe> {
        preflightFailure(credential.baseUrl)?.let { reason ->
            Log.w("HAConnect", "connect probe refused before dial: $reason")
            return Result.failure(ConnectFailureException(reason))
        }
        val client =
            BridgeClients.create(
                baseUrl = credential.baseUrl,
                integrationId = credential.integrationId,
                apiSecret = credential.apiSecret,
            )
        return try {
            val status =
                withTimeout(PROBE_TIMEOUT_MS) {
                    val body = client.requestText("GET", "/status")
                    json.decodeFromString(BridgeStatus.serializer(), body)
                }
            Result.success(ConnectionProbe(client, credential.withFrontendOrigin(status.frontendBaseUrl)))
        } catch (e: TimeoutCancellationException) {
            Log.w("HAConnect", "connect probe timed out after ${PROBE_TIMEOUT_MS}ms", e)
            Result.failure(ConnectFailureException(ConnectFailureReason.Unreachable, e))
        } catch (e: Exception) {
            val reason = ConnectFailureMapper.classify(credential.baseUrl, e)
            Log.w("HAConnect", "connect probe failed ($reason): ${e.message}", e)
            Result.failure(ConnectFailureException(reason, e))
        }
    }

    private fun preflightFailure(baseUrl: String): ConnectFailureReason? =
        ConnectFailureClassifier
            .classify(ConnectFailureClassifier.schemeOf(baseUrl))
            .takeIf { it != ConnectFailureReason.Unknown }

    /** Re-resolve the frontend origin for an already-saved connection (e.g. on
     *  app start) over a fresh `GET /status` and return the refreshed credential.
     *  Never throws — on any failure the existing [ConnectionCredential.frontendBaseUrl]
     *  is preserved. Lets connections saved before this field existed self-heal
     *  without a manual reconnect. */
    suspend fun refreshFrontendOrigin(credential: ConnectionCredential): ConnectionCredential {
        val client =
            BridgeClients.create(
                baseUrl = credential.baseUrl,
                integrationId = credential.integrationId,
                apiSecret = credential.apiSecret,
            )
        return try {
            val status = client.getStatus()
            credential.withFrontendOrigin(status.frontendBaseUrl)
        } catch (e: Exception) {
            Log.w("HAConnect", "status re-probe failed: ${e.message}")
            credential
        } finally {
            client.close()
        }
    }

    private fun ConnectionCredential.withFrontendOrigin(advertised: String?): ConnectionCredential {
        val resolved =
            PublicConfig.resolveFrontendOrigin(
                frontendBaseUrl = advertised,
                clientBaseUrl = null,
                connectionBaseUrl = baseUrl,
            )
        Log.i("HAConnect", "resolved frontend origin: $resolved (advertised=$advertised, base=$baseUrl)")
        return copy(frontendBaseUrl = resolved)
    }

    companion object {
        /** Bounds one connect attempt so the button cannot sit on
         *  "Connecting…" for the SDK's full retry budget. */
        internal const val PROBE_TIMEOUT_MS = 20_000L
    }
}
