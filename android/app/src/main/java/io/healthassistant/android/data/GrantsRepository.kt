package io.healthassistant.android.data

import io.healthassistant.bridge.BridgeException
import io.healthassistant.shared.bridge.BridgeClients
import io.healthassistant.shared.data.GrantsEnvelope
import io.healthassistant.shared.data.ServerFeature
import io.healthassistant.shared.data.ServerFeatureCache
import io.healthassistant.shared.data.isDisabled
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import java.util.UUID

/** One outbound access grant as the owner sees it. `name` may be null when the
 *  server cannot resolve a label; the screen supplies the fallback copy. */
data class GrantItem(
    val id: String,
    val name: String?,
    val scope: String,
    val status: String,
    val expiresAt: String?,
)

sealed interface GrantsResult {
    data class Loaded(
        val grants: List<GrantItem>,
    ) : GrantsResult

    /** The bridge reports the grants flag off (404 `feature_disabled`). */
    data object FeatureDisabled : GrantsResult

    data class Failed(
        val forbidden: Boolean = false,
    ) : GrantsResult
}

sealed interface RevokeResult {
    data object Revoked : RevokeResult

    data class Failed(
        val forbidden: Boolean = false,
    ) : RevokeResult
}

/** The owner-side grant surface: the active patient's outbound grants and a
 *  revoke. Caregiver acceptance and caregiver reads stay in the web app. */
interface GrantsSource {
    suspend fun list(): GrantsResult

    suspend fun revoke(grantId: String): RevokeResult
}

/**
 * Bridge-backed [GrantsSource]. A fresh client is created per call and closed
 * afterwards, so the source always talks to the connection it was built for
 * (never a stale or shared active client).
 */
class BridgeGrantsSource(
    private val baseUrl: String,
    private val integrationId: String,
    private val apiSecret: String?,
    private val allowCleartext: Boolean = false,
) : GrantsSource {
    override suspend fun list(): GrantsResult {
        if (ServerFeatureCache.get(baseUrl, integrationId).isDisabled(ServerFeature.GRANTS)) {
            return GrantsResult.FeatureDisabled
        }
        val client = newClient()
        return try {
            val envelope =
                json.decodeFromString(
                    GrantsEnvelope.serializer(),
                    client.requestText("GET", "/grants"),
                )
            GrantsResult.Loaded(
                envelope.data.map {
                    GrantItem(
                        id = it.id,
                        name = it.granteeLabel,
                        scope = it.permission,
                        status = it.status,
                        expiresAt = it.expiresAt,
                    )
                },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: BridgeException) {
            if (e.statusCode == 404 && e.code == "feature_disabled") {
                GrantsResult.FeatureDisabled
            } else {
                GrantsResult.Failed(forbidden = e.statusCode == 403)
            }
        } catch (e: Exception) {
            GrantsResult.Failed()
        } finally {
            client.close()
        }
    }

    override suspend fun revoke(grantId: String): RevokeResult {
        // Never interpolate an arbitrary string into the request path.
        val id =
            runCatching { UUID.fromString(grantId).toString() }.getOrNull()
                ?: return RevokeResult.Failed()
        val client = newClient()
        return try {
            client.requestText("DELETE", "/grants/$id")
            RevokeResult.Revoked
        } catch (e: CancellationException) {
            throw e
        } catch (e: BridgeException) {
            RevokeResult.Failed(forbidden = e.statusCode == 403)
        } catch (e: Exception) {
            RevokeResult.Failed()
        } finally {
            client.close()
        }
    }

    private fun newClient() = BridgeClients.create(baseUrl, integrationId, apiSecret, allowCleartext)

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
    }
}
