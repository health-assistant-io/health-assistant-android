package io.healthassistant.shared.data

/**
 * Whether a new server surface (timeline, search) can be used by this
 * connection. The bridge answers `404 feature_disabled` when the operator's
 * kill-switch is off, and `403` when the credential's grants do not include
 * the route; both are named states, never "no records".
 */
enum class SurfaceAvailability { UNKNOWN, ENABLED, DISABLED, NOT_PERMITTED }

/**
 * Classify a probe response. A `404 feature_disabled` is [SurfaceAvailability.DISABLED];
 * a `403` is [SurfaceAvailability.NOT_PERMITTED]; any other success or client
 * error proves the route exists, so it is [SurfaceAvailability.ENABLED]. A
 * plain `404` (an older server without the route) stays [SurfaceAvailability.UNKNOWN]
 * so the app does not hide a tab it cannot explain.
 */
fun surfaceAvailability(
    statusCode: Int,
    code: String?,
): SurfaceAvailability =
    when {
        statusCode == 404 && code == "feature_disabled" -> SurfaceAvailability.DISABLED
        statusCode == 404 -> SurfaceAvailability.UNKNOWN
        statusCode == 403 -> SurfaceAvailability.NOT_PERMITTED
        statusCode in 200..499 -> SurfaceAvailability.ENABLED
        else -> SurfaceAvailability.UNKNOWN
    }
