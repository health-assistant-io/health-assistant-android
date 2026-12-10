package io.healthassistant.shared.source

import io.healthassistant.shared.healthconnect.HcType
import io.healthassistant.shared.healthconnect.RawSample
import kotlin.math.floor

/**
 * One Health Connect aggregate total for a read period.
 *
 * @param startMs period start (inclusive).
 * @param endMs period end (exclusive); the resolved sample is timestamped at this
 *   boundary.
 * @param source the Health Connect data-origin package name, when known.
 */
data class DailyTotal(
    val hcType: HcType,
    val value: Double,
    val unit: String,
    val startMs: Long,
    val endMs: Long,
    val source: String? = null,
)

/**
 * One local day after de-duplication.
 *
 * @param sources the per-origin totals that fed the day, kept available for a
 *   future data-quality view even though [RawSample] cannot carry them.
 */
data class DailyAggregate(
    val hcType: HcType,
    val value: Double,
    val unit: String,
    val endMs: Long,
    val sources: Map<String, Double>,
)

/**
 * Collapses Health Connect aggregate totals into at most one [RawSample] per
 * local calendar day.
 *
 * The Android adapter aggregates each data origin separately (Health Connect
 * does not expose per-origin groups from a single aggregate call). Rows that
 * land on the same local day are therefore de-duplicated by taking the largest
 * per-origin total rather than summing them, so two apps reporting the same
 * activity for a day yield 1,000 steps, not 2,000. Days with no positive total
 * produce no sample.
 */
object DailyAggregation {
    private const val DAY_MS = 86_400_000L

    fun resolve(
        totals: List<DailyTotal>,
        zoneOffsetMs: Long = 0L,
    ): List<DailyAggregate> =
        totals
            .filter { it.value.isFinite() && it.value > 0.0 }
            .groupBy { it.hcType to localDay(it.endMs, zoneOffsetMs) }
            .map { (_, day) ->
                val sources =
                    day
                        .groupBy { it.source ?: UNKNOWN_SOURCE }
                        .mapValues { (_, rows) -> rows.maxOf { it.value } }
                val latest = day.maxByOrNull { it.endMs }!!
                DailyAggregate(
                    hcType = latest.hcType,
                    value = sources.values.max(),
                    unit = latest.unit,
                    endMs = latest.endMs,
                    sources = sources,
                )
            }.sortedBy { it.endMs }

    fun toSamples(
        totals: List<DailyTotal>,
        zoneOffsetMs: Long = 0L,
    ): List<RawSample> =
        resolve(totals, zoneOffsetMs).map {
            RawSample(
                hcType = it.hcType,
                value = it.value,
                unit = it.unit,
                timestamp = kotlin.time.Instant.fromEpochMilliseconds(it.endMs).toString(),
            )
        }

    private fun localDay(
        ms: Long,
        offsetMs: Long,
    ): Long = floor((ms + offsetMs).toDouble() / DAY_MS).toLong()

    const val UNKNOWN_SOURCE = "unknown"
}
