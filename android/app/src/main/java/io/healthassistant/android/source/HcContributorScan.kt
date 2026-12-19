package io.healthassistant.android.source

import io.healthassistant.shared.healthconnect.HcType

/**
 * The record types the Connected apps scan checks. A 30-day, one-page-per-type
 * read is bounded and fast enough to run on screen open; narrowing to these
 * common types avoids 36 serial Health Connect queries. Types the user has not
 * granted are skipped before the query.
 */
val CONTRIBUTOR_RECORD_TYPES: List<HcType> =
    listOf(
        HcType.HEART_RATE,
        HcType.STEPS,
        HcType.SLEEP_DURATION,
        HcType.WEIGHT,
        HcType.BLOOD_PRESSURE_SYS,
        HcType.BLOOD_GLUCOSE,
        HcType.OXYGEN_SATURATION,
        HcType.BODY_TEMPERATURE,
        HcType.DISTANCE,
        HcType.CALORIES,
        HcType.EXERCISE_SESSION,
        HcType.RESTING_HEART_RATE,
        HcType.HRV_RMSSD,
        HcType.BODY_FAT,
        HcType.HYDRATION,
        HcType.RESPIRATION_RATE,
    )

const val CONTRIBUTOR_WINDOW_DAYS: Long = 30
const val CONTRIBUTOR_PAGE_SIZE: Int = 50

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
