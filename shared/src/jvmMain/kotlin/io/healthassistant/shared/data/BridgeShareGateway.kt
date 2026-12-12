package io.healthassistant.shared.data

import io.healthassistant.bridge.BridgeClient
import io.healthassistant.bridge.BridgeException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * `/share-links` over the bridge SDK. Creation returns the code exactly once;
 * the list carries dates and status only; revoke is immediate and idempotent.
 * A 404 `feature_disabled` is the operator's kill-switch, a 403 is a credential
 * that may not mint links; both stay named states.
 */
class BridgeShareGateway(
    private val client: BridgeClient,
) : ShareGateway {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = false }

    override suspend fun create(
        expiryDays: Int,
        passcodeLength: SharePasscodeLength,
        since: String?,
        locale: String?,
    ): ShareCreateResult {
        if (disabled(ServerFeature.SHARE_LINKS)) return ShareCreateResult.FeatureDisabled
        return try {
            val body =
                json
                    .encodeToString(
                        JsonObject.serializer(),
                        shareCreateRequest(expiryDays, passcodeLength, since, locale),
                    ).encodeToByteArray()
            val text = client.requestText("POST", "/share-links", body)
            ShareCreateResult.Created(json.decodeFromString(ShareLinkCreated.serializer(), text))
        } catch (e: CancellationException) {
            throw e
        } catch (e: BridgeException) {
            when (surfaceAvailability(e.statusCode, e.code)) {
                SurfaceAvailability.DISABLED -> ShareCreateResult.FeatureDisabled
                SurfaceAvailability.NOT_PERMITTED -> ShareCreateResult.NotPermitted
                else -> ShareCreateResult.Unavailable(e.code)
            }
        } catch (e: Exception) {
            ShareCreateResult.Unavailable()
        }
    }

    override suspend fun list(): ShareListResult {
        if (disabled(ServerFeature.SHARE_LINKS)) return ShareListResult.FeatureDisabled
        return try {
            val text = client.requestText("GET", "/share-links")
            ShareListResult.Rows(
                json.decodeFromString(ShareLinksEnvelope.serializer(), text).data,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: BridgeException) {
            when (surfaceAvailability(e.statusCode, e.code)) {
                SurfaceAvailability.DISABLED -> ShareListResult.FeatureDisabled
                SurfaceAvailability.NOT_PERMITTED -> ShareListResult.NotPermitted
                else -> ShareListResult.Unavailable(e.code)
            }
        } catch (e: Exception) {
            ShareListResult.Unavailable()
        }
    }

    /** `POST /summary` with `format=pdf`; the server-rendered artifact's bytes. */
    suspend fun pdfSummary(since: String? = null): SummaryPdfResult {
        if (disabled(ServerFeature.SUMMARY)) return SummaryPdfResult.FeatureDisabled
        return try {
            val body =
                json
                    .encodeToString(
                        JsonObject.serializer(),
                        buildJsonObject {
                            put("format", "pdf")
                            since?.takeIf { it.isNotBlank() }?.let { put("since", it) }
                        },
                    ).encodeToByteArray()
            val bytes = client.requestBytes("POST", "/summary", body)
            if (bytes.size >= 4 && bytes[0] == '%'.code.toByte() && bytes[1] == 'P'.code.toByte() &&
                bytes[2] == 'D'.code.toByte() && bytes[3] == 'F'.code.toByte()
            ) {
                SummaryPdfResult.Pdf(bytes)
            } else {
                SummaryPdfResult.Unavailable("not_pdf")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: BridgeException) {
            when (surfaceAvailability(e.statusCode, e.code)) {
                SurfaceAvailability.DISABLED -> SummaryPdfResult.FeatureDisabled
                SurfaceAvailability.NOT_PERMITTED -> SummaryPdfResult.NotPermitted
                else -> SummaryPdfResult.Unavailable(e.code)
            }
        } catch (e: Exception) {
            SummaryPdfResult.Unavailable()
        }
    }

    override suspend fun revoke(id: String): ShareRevokeResult {
        if (disabled(ServerFeature.SHARE_LINKS)) return ShareRevokeResult.FeatureDisabled
        return try {
            client.requestText("DELETE", "/share-links/$id")
            ShareRevokeResult.Revoked
        } catch (e: CancellationException) {
            throw e
        } catch (e: BridgeException) {
            when (surfaceAvailability(e.statusCode, e.code)) {
                SurfaceAvailability.DISABLED -> ShareRevokeResult.FeatureDisabled
                SurfaceAvailability.NOT_PERMITTED -> ShareRevokeResult.NotPermitted
                else ->
                    if (e.statusCode == 404) {
                        ShareRevokeResult.NotFound
                    } else {
                        ShareRevokeResult.Unavailable(e.code)
                    }
            }
        } catch (e: Exception) {
            ShareRevokeResult.Unavailable()
        }
    }

    private fun disabled(feature: ServerFeature): Boolean =
        ServerFeatureCache.get(client.integrationId).isDisabled(feature)
}
