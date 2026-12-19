package io.healthassistant.android.source

import io.healthassistant.shared.healthconnect.HcType
import kotlinx.coroutines.CancellationException

/**
 * Every record type Health Assistant reads. The Connected apps scan checks
 * each granted type with one bounded page (the newest [CONTRIBUTOR_PAGE_SIZE]
 * records in the 30-day window) rather than paging further.
 */
val CONTRIBUTOR_RECORD_TYPES: List<HcType> = HcType.entries.toList()

const val CONTRIBUTOR_WINDOW_DAYS: Long = 30
const val CONTRIBUTOR_PAGE_SIZE: Int = 50

/** One scanned record's origin package and end instant (epoch ms). */
data class HcContributorRecord(
    val packageName: String?,
    val endMs: Long?,
)

data class HcContributorActivity(
    val packageName: String,
    val type: HcType,
    val lastSeenMs: Long,
)

data class HcContributorOrigin(
    val packageName: String,
    val types: List<HcType>,
    val lastSeenMs: Long,
)

/**
 * Pure orchestration seam for the Connected apps scan: one page per allowed
 * type in [CONTRIBUTOR_RECORD_TYPES] order via [fetchPage]. Types not in
 * [allowedTypes] are never fetched; a type whose fetch throws (for example a
 * SecurityException) is skipped while the remaining types still report.
 * Records with a null/blank origin or null/negative end instant are ignored;
 * [HcContributorOrigin.lastSeenMs] is the newest record end time found.
 */
suspend fun scanContributorTypes(
    allowedTypes: Set<HcType>,
    fetchPage: suspend (HcType) -> List<HcContributorRecord>,
): List<HcContributorOrigin> {
    val latest = HashMap<Pair<HcType, String>, Long>()
    for (type in CONTRIBUTOR_RECORD_TYPES) {
        if (type !in allowedTypes) continue
        val records =
            try {
                fetchPage(type)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                continue
            }
        for (record in records) {
            val packageName = record.packageName?.takeIf { it.isNotBlank() } ?: continue
            val endMs = record.endMs?.takeIf { it >= 0L } ?: continue
            val key = type to packageName
            val previous = latest[key]
            if (previous == null || endMs > previous) latest[key] = endMs
        }
    }
    return groupContributorActivity(
        latest.map { (key, lastSeenMs) ->
            HcContributorActivity(
                packageName = key.second,
                type = key.first,
                lastSeenMs = lastSeenMs,
            )
        },
    )
}

fun groupContributorActivity(activity: List<HcContributorActivity>): List<HcContributorOrigin> =
    activity
        .groupBy { it.packageName }
        .map { (packageName, rows) ->
            HcContributorOrigin(
                packageName = packageName,
                types = rows.sortedBy { it.type.ordinal }.map { it.type }.distinct(),
                lastSeenMs = rows.maxOf { it.lastSeenMs },
            )
        }.sortedByDescending { it.lastSeenMs }
