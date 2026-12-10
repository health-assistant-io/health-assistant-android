package io.healthassistant.shared.source

/** Why a health source can or cannot be read, as a named state the UI can explain. */
enum class HcAvailability {
    AVAILABLE,
    NO_PROVIDER,
    UPDATE_REQUIRED,
    PERMISSION_DENIED,
}

/**
 * Pure mapping of the platform probe to [HcAvailability]. Android's
 * `HealthConnectClient.getSdkStatus` returns 1 (unavailable), 2 (provider update
 * required) or 3 (available); this mirrors those values so a JVM test can prove
 * every state without the SDK.
 */
object HcAvailabilityProbe {
    const val SDK_UNAVAILABLE = 1
    const val SDK_UPDATE_REQUIRED = 2
    const val SDK_AVAILABLE = 3

    fun fromStatus(status: Int): HcAvailability =
        when (status) {
            SDK_UPDATE_REQUIRED -> HcAvailability.UPDATE_REQUIRED
            SDK_AVAILABLE -> HcAvailability.AVAILABLE
            else -> HcAvailability.NO_PROVIDER
        }

    fun resolve(status: Int, hasReadPermission: Boolean): HcAvailability =
        if (status == SDK_AVAILABLE && !hasReadPermission) {
            HcAvailability.PERMISSION_DENIED
        } else {
            fromStatus(status)
        }
}
