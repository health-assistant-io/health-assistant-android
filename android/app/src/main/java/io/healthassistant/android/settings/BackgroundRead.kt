package io.healthassistant.android.settings

/**
 * W1.3 — background Health Connect reads. Android 15 (API 35) requires
 * `READ_HEALTH_DATA_IN_BACKGROUND` before a process in the background may read
 * health data; below that the permission does not exist, so background reads
 * keep working as before.
 */
object BackgroundReadPermission {
    /** `READ_HEALTH_DATA_IN_BACKGROUND` was introduced in Android 15. */
    const val FIRST_API_WITH_BACKGROUND_READS = 35

    fun isSupported(apiLevel: Int): Boolean = apiLevel >= FIRST_API_WITH_BACKGROUND_READS
}

/**
 * The one decision the worker makes before reading Health Connect. Pure so a
 * JVM test pins every input; [SyncWorker] must call this rather than inlining a
 * truthy gate (otherwise the persisted setting would be write-only).
 */
object BackgroundReadPolicy {
    /**
     * @param isForeground the app has a started activity (foreground reads never
     *   need the background grant).
     * @param backgroundReadsEnabled the persisted `backgroundReadsEnabled` setting.
     * @param backgroundReadsGranted Health Connect reports the background grant.
     * @param apiLevel the device API level ([BackgroundReadPermission]).
     */
    fun decideSyncRead(
        isForeground: Boolean,
        backgroundReadsEnabled: Boolean,
        backgroundReadsGranted: Boolean,
        apiLevel: Int,
    ): Boolean =
        when {
            isForeground -> true
            !BackgroundReadPermission.isSupported(apiLevel) -> true
            else -> backgroundReadsEnabled && backgroundReadsGranted
        }
}

/**
 * Live background-read state for the sync screen: whether this OS needs the
 * grant, and whether the user has granted it. `required == false` means the
 * grant is not applicable and the setting is the only gate.
 */
data class BackgroundReadStatus(
    val required: Boolean,
    val granted: Boolean,
) {
    val missingGrant: Boolean get() = required && !granted
}
