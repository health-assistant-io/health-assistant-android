package io.healthassistant.android.settings

/**
 * Pure coverage decision for the one-time Health Connect history import
 * (BUG-031). Health Connect only exposes roughly the last 30 days unless
 * `READ_HEALTH_DATA_HISTORY` is granted, so the coverage the app advertises
 * must follow the grant instead of the requested window.
 *
 * Without the grant the window is clamped to the install date (the current
 * from-install behavior); with it, the floor the user chose is the floor the
 * import actually reads and later reports as "history from <date>".
 */
object HistoryImport {
    /**
     * The window a history import would cover.
     *
     * @param fromMs the oldest epoch-ms the import may read.
     * @param mayIncludeHistoryOlderThanInstall true only when the history grant
     *   lets the app read data that predates the app install.
     */
    data class Coverage(
        val fromMs: Long,
        val mayIncludeHistoryOlderThanInstall: Boolean,
    )

    fun decideCoverage(
        historyPermissionGranted: Boolean,
        requestedFloorMs: Long,
        installMs: Long,
    ): Coverage {
        val floor = if (historyPermissionGranted) requestedFloorMs else installMs
        return Coverage(
            fromMs = floor,
            mayIncludeHistoryOlderThanInstall = historyPermissionGranted && floor < installMs,
        )
    }
}
