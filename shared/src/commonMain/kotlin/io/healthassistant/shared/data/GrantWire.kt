package io.healthassistant.shared.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Local wire DTOs for the bridge's owner-side `GET /grants` envelope.
 * Deliberately local (`@Serializable`, keys pinned to the server response)
 * rather than a generated bridge model that may be absent from the published
 * SDK artifact. The server shapes are `_list_grants`, `_grant_summary` and
 * `_read_envelope` in the bridge provider.
 */
@Serializable
data class GrantWire(
    val id: String,
    @SerialName("grantee_label") val granteeLabel: String? = null,
    @SerialName("grantee_user_id") val granteeUserId: String? = null,
    @SerialName("grantee_doctor_id") val granteeDoctorId: String? = null,
    val permission: String = "",
    val source: String = "",
    val status: String = "",
    @SerialName("granted_at") val grantedAt: String? = null,
    @SerialName("expires_at") val expiresAt: String? = null,
)

@Serializable
data class GrantsEnvelope(
    val data: List<GrantWire> = emptyList(),
    val cursor: String? = null,
    @SerialName("cached_at") val cachedAt: String? = null,
)
