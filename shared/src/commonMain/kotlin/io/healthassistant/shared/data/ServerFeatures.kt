package io.healthassistant.shared.data

/** The operator kill-switches reported by the signed `GET /status` handshake. */
enum class ServerFeature(
    val wireName: String,
) {
    TIMELINE("timeline"),
    SEARCH("search"),
    SUMMARY("summary"),
    SHARE_LINKS("share_links"),
    GRANTS("grants"),
    CATALOG("catalog"),
    CGM_ANALYTICS("cgm_analytics"),
}

/**
 * The server's surface flags, resolved in one handshake.
 *
 * [reported] is false for a server that predates `surface_flags`; the caller
 * must then let the route answer and keep the `404 feature_disabled` fallback.
 * When the flag list is present, every surface is known before its first call.
 */
data class ServerFeatures(
    val reported: Boolean = false,
    val enabled: Set<ServerFeature> = emptySet(),
) {
    fun availability(feature: ServerFeature): SurfaceAvailability =
        when {
            !reported -> SurfaceAvailability.UNKNOWN
            feature in enabled -> SurfaceAvailability.ENABLED
            else -> SurfaceAvailability.DISABLED
        }

    companion object {
        val Unreported = ServerFeatures()

        /** `null` is an older server; `emptyList()` is every surface switched off. */
        fun fromEnvelope(flags: List<String>?): ServerFeatures =
            if (flags == null) {
                Unreported
            } else {
                ServerFeatures(
                    reported = true,
                    enabled = ServerFeature.entries.filter { it.wireName in flags }.toSet(),
                )
            }
    }
}
