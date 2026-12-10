package io.healthassistant.shared.notifications

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * One row of `GET /notifications/preferences`.
 *
 * Defined locally in `shared` (not imported from `io.healthassistant.bridge`)
 * because the published bridge-models artifact lags the in-repo generator: the
 * wire shape is stable (server `NotificationKindMeta.to_dict()` + computed
 * `enabled`), while the published SDK model is not. This is the contract; the
 * serialization test pins every key.
 */
@Serializable
data class ServerNotificationPreference(
    @SerialName("kind_id") val kindId: String,
    val label: String? = null,
    val group: String? = null,
    @SerialName("manage_url") val manageUrl: String = "",
    val mutable: Boolean = true,
    @SerialName("default_enabled") val defaultEnabled: Boolean = false,
    val enabled: Boolean? = null,
)

/** The bridge read envelope for the preferences list. */
@Serializable
data class ServerNotificationPreferencesEnvelope(
    val data: List<ServerNotificationPreference> = emptyList(),
    val cursor: String? = null,
    @SerialName("cached_at") val cachedAt: String? = null,
)
