package io.healthassistant.android.settings

/**
 * W1.3 — background Health Connect reads. Android 15 (API 35) requires
 * `READ_HEALTH_DATA_IN_BACKGROUND` before a process in the background may read
 * health data; below that the permission does not exist, so background reads
 * keep working as before. The policy is pure so a JVM test proves that the
 * persisted setting actually gates the worker (not a write-only toggle).
 */
object BackgroundReadPermission {
    /** `READ_HEALTH_DATA_IN_BACKGROUND` was introduced in Android 15. */
    const val FIRST_API_WITH_BACKGROUND_READS = 35

    fun isSupported(apiLevel: Int): Boolean = apiLevel >= FIRST_API_WITH_BACKGROUND_READS
}

object BackgroundReadPolicy {
    /**
     * May the worker read Health Connect right now?
     *
     * @param isForeground the app has a started activity (foreground reads never
     *   need the background grant).
     * @param enabled the user's persisted `backgroundReadsEnabled` setting.
     * @param permissionRequired the OS requires the background permission.
     * @param permissionGranted Health Connect reports the background grant.
     */
    fun canRead(
        isForeground: Boolean,
        enabled: Boolean,
        permissionRequired: Boolean,
        permissionGranted: Boolean,
    ): Boolean =
        when {
            isForeground -> true
            !permissionRequired -> true
            else -> enabled && permissionGranted
        }
}
