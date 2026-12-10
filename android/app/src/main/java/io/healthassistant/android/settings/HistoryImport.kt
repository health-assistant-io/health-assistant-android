package io.healthassistant.android.settings

/**
 * The one-time Health Connect history import (W1.2 / H11). Health Connect only
 * exposes roughly the last 30 days unless `READ_HEALTH_DATA_HISTORY` is granted
 * (Android 14+), so the coverage the app advertises must follow the grant
 * instead of the requested sync window.
 *
 * The import window is named here explicitly — it is not the 7-day incremental
 * sync window ([SyncHistoryWindow]) — so the three numbers that used to
 * coexist (7-day sync, 30-day copy, 90-day import) stop being conflated.
 */
object HistoryImport {
    /** Default import depth when the history grant lets us read pre-install data. */
    const val IMPORT_DAYS_WITH_HISTORY = 90L

    /** Honest cap on Android 12/13, where the history permission does not exist. */
    const val IMPORT_DAYS_WITHOUT_HISTORY = 30L

    /** Android 14 (API 34) introduced `READ_HEALTH_DATA_HISTORY`. */
    const val FIRST_API_WITH_HISTORY = 34

    private const val DAY_MS = 24L * 60L * 60L * 1000L

    /** True only where `READ_HEALTH_DATA_HISTORY` exists. */
    fun isSupported(apiLevel: Int): Boolean = apiLevel >= FIRST_API_WITH_HISTORY

    /** The oldest epoch-ms an import may read, gated by the history grant. */
    fun importFloor(
        nowMs: Long,
        historyPermissionGranted: Boolean,
    ): Long {
        val days = if (historyPermissionGranted) IMPORT_DAYS_WITH_HISTORY else IMPORT_DAYS_WITHOUT_HISTORY
        return nowMs - days * DAY_MS
    }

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

    /**
     * The effective coverage for a real device: 90 days with the grant, ~30 days
     * (or the install date, if newer) without it.
     */
    fun coverageFor(
        nowMs: Long,
        historyPermissionGranted: Boolean,
        installMs: Long,
    ): Coverage {
        val requested = importFloor(nowMs, historyPermissionGranted)
        val floor = if (historyPermissionGranted) requested else maxOf(installMs, requested)
        return Coverage(
            fromMs = floor,
            mayIncludeHistoryOlderThanInstall = historyPermissionGranted && floor < installMs,
        )
    }
}

/**
 * Bounded progress for an in-flight import: the walk checkpoint relative to the
 * import floor, so the UI can show a determinate bar instead of a spinner.
 */
object BackfillProgress {
    fun fraction(
        targetFromMs: Long,
        checkpointMs: Long?,
        nowMs: Long,
    ): Float {
        if (checkpointMs == null || nowMs <= targetFromMs) return 0f
        val total = (nowMs - targetFromMs).toFloat()
        val done = (checkpointMs - targetFromMs).toFloat()
        return (done / total).coerceIn(0f, 1f)
    }
}
