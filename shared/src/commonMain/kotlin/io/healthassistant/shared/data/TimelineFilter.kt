package io.healthassistant.shared.data

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.time.Instant

/** The merged timeline sources, in the bridge's closed wire vocabulary. */
enum class TimelineSource(val wire: String) {
    OBSERVATION("observation"),
    EXAMINATION("examination"),
    DOCUMENT("document"),
    CLINICAL_EVENT("clinical_event"),
    DOSE("dose"),
    ;

    companion object {
        fun fromWire(raw: String?): TimelineSource? = entries.firstOrNull { it.wire == raw }
    }
}

/** Bounded date narrowing; [fromIso] is the inclusive lower bound the bridge expects. */
enum class TimelineDateRange {
    ALL,
    LAST_5_YEARS,
    LAST_YEAR,
    ;

    fun fromIso(nowMs: Long): String? {
        val days =
            when (this) {
                ALL -> return null
                LAST_5_YEARS -> 5 * 365
                LAST_YEAR -> 365
            }
        return Instant
            .fromEpochMilliseconds(nowMs)
            .toLocalDateTime(TimeZone.UTC)
            .date
            .minus(days, DateTimeUnit.DAY)
            .toString()
    }
}

/**
 * Type + date narrowing sent in the signed `POST /timeline` body. [key] is the
 * cache scope: a cached page is only reused for the exact filter that produced
 * it, so a type/date change never reuses another view's rows.
 */
data class TimelineFilter(
    val types: Set<TimelineSource> = emptySet(),
    val dateRange: TimelineDateRange = TimelineDateRange.ALL,
    val from: String? = null,
) {
    /** The bridge accepts a comma-separated `type` value. */
    val typeParam: String?
        get() = types.takeIf { it.isNotEmpty() }?.map { it.wire }?.sorted()?.joinToString(",")

    val key: String get() = "${typeParam ?: ""}|${from ?: ""}"
}

/** The signed `POST /timeline` body — no query or date ever travels in the URL. */
fun timelineRequest(
    cursor: String?,
    filter: TimelineFilter,
    limit: Int,
): JsonObject =
    buildJsonObject {
        cursor?.let { put("cursor", it) }
        filter.typeParam?.let { put("type", it) }
        filter.from?.let { put("from", it) }
        put("limit", limit)
    }
