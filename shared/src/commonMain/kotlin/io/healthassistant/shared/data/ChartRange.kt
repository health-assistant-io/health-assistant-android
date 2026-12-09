package io.healthassistant.shared.data

/** Time ranges for the Insights charts. Pure Kotlin so the since/until mapping
 *  is JVM-testable; labels resolve to resources in the app layer. */
enum class ChartRange(val days: Long) {
    ONE_WEEK(7),
    ONE_MONTH(30),
    THREE_MONTHS(90),
    ONE_YEAR(365),
    ;

    /** ISO-8601 `since` floor for a "now" epoch-ms (inclusive of the range). */
    fun sinceIso(nowEpochMs: Long): String =
        kotlin.time.Instant.fromEpochMilliseconds(nowEpochMs - days * MILLIS_PER_DAY).toString()

    /** ISO-8601 `until` ceiling (now). */
    fun untilIso(nowEpochMs: Long): String = kotlin.time.Instant.fromEpochMilliseconds(nowEpochMs).toString()

    private companion object {
        const val MILLIS_PER_DAY = 86_400_000L
    }
}
