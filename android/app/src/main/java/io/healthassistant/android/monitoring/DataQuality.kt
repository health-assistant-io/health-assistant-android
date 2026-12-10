package io.healthassistant.android.monitoring

import io.healthassistant.android.R
import io.healthassistant.android.settings.SyncSettings
import io.healthassistant.shared.healthconnect.HcType
import io.healthassistant.shared.source.HcAvailability
import io.healthassistant.shared.source.HcErrorClass
import io.healthassistant.shared.source.HcTypeHealth
import io.healthassistant.shared.sync.SyncOutcome

/** The kind of registered source; the Health Connect availability matrix only
 *  applies to [HEALTH_CONNECT]. Manual entry is on-device and never has a
 *  provider/permission/backfill state. */
enum class SourceKind {
    HEALTH_CONNECT,
    MANUAL,
    OTHER,
    ;

    companion object {
        fun fromId(sourceId: String): SourceKind =
            when (sourceId) {
                "health_connect" -> HEALTH_CONNECT
                "manual" -> MANUAL
                else -> OTHER
            }
    }
}

/** Why a metric has no readings. The first three come from the W1.1
 *  availability states; the rest reuse W1.2/W1.3 settings and the W1.0a
 *  `/sync` counters — this is not a second availability model. */
enum class EmptyReason {
    NO_PROVIDER,
    UPDATE_REQUIRED,
    PERMISSION_DENIED,
    SOURCE_OFF,
    BACKFILL_PENDING,
    SERVER_UNSUPPORTED,
    SERVER_REJECTED,
    NO_READINGS,
}

/** The localized copy for one reason; kept pure so a JVM test proves every
 *  reason has copy and none falls through to a generic message. */
data class ReasonCopy(
    val titleRes: Int,
    val bodyRes: Int,
)

fun emptyReasonCopy(reason: EmptyReason): ReasonCopy =
    when (reason) {
        EmptyReason.NO_PROVIDER ->
            ReasonCopy(R.string.data_quality_reason_no_provider_title, R.string.data_quality_reason_no_provider_body)
        EmptyReason.UPDATE_REQUIRED ->
            ReasonCopy(R.string.data_quality_reason_update_required_title, R.string.data_quality_reason_update_required_body)
        EmptyReason.PERMISSION_DENIED ->
            ReasonCopy(R.string.data_quality_reason_permission_title, R.string.data_quality_reason_permission_body)
        EmptyReason.SOURCE_OFF ->
            ReasonCopy(R.string.data_quality_reason_source_off_title, R.string.data_quality_reason_source_off_body)
        EmptyReason.BACKFILL_PENDING ->
            ReasonCopy(R.string.data_quality_reason_backfill_title, R.string.data_quality_reason_backfill_body)
        EmptyReason.SERVER_UNSUPPORTED ->
            ReasonCopy(R.string.data_quality_reason_server_title, R.string.data_quality_reason_server_body)
        EmptyReason.SERVER_REJECTED ->
            ReasonCopy(R.string.data_quality_reason_rejected_title, R.string.data_quality_reason_rejected_body)
        EmptyReason.NO_READINGS ->
            ReasonCopy(R.string.data_quality_reason_no_readings_title, R.string.data_quality_reason_no_readings_body)
    }

/** One metric's data-quality row. Counters only — no values and no server names. */
data class MetricQuality(
    val type: HcType,
    val enabled: Boolean,
    val totalSynced: Int?,
    val lastSampleAtMs: Long?,
    val emptyReason: EmptyReason?,
    val mappingGaps: Int,
    val rejected: Int,
    val possibleDuplicates: Int,
)

/** Per-source coverage + empty reasons + the `/sync` counters. */
data class SourceQuality(
    val sourceId: String,
    val displayName: String,
    val kind: SourceKind,
    val availability: HcAvailability,
    val sourceEnabled: Boolean,
    val coverageFromMs: Long?,
    val coveragePendingFromMs: Long?,
    val metrics: List<MetricQuality>,
    val rejected: Int,
    val mappingGaps: Int,
    val possibleDuplicates: Int,
    val lastSampleAtMs: Long?,
) {
    val emptyCount: Int get() = metrics.count { it.emptyReason != null }
    val gapCount: Int get() = metrics.count { it.isGap() }
}

data class DataQualityState(
    val sources: List<SourceQuality> = emptyList(),
) {
    val hasAnyData: Boolean get() = sources.any { source -> source.metrics.any { (it.totalSynced ?: 0) > 0 || it.lastSampleAtMs != null } }
}

private const val GAP_THRESHOLD_MS = 2L * 24 * 60 * 60 * 1000

/** A metric that has synced before and whose newest sample is old is a visible
 *  gap. A null last sample means "unknown" (data written before samples were
 *  stamped), never a gap. */
fun MetricQuality.isGap(nowMs: Long = System.currentTimeMillis()): Boolean {
    if (!enabled) return false
    val total = totalSynced ?: return false
    if (total <= 0) return false
    val last = lastSampleAtMs ?: return false
    return nowMs - last > GAP_THRESHOLD_MS
}

/** Pure reason selection. Manual/other sources never inherit the Health Connect
 *  availability, permission or backfill state; they are simply "no readings"
 *  until data arrives. For Health Connect the order is: availability → source/
 *  type off → permission → catalog gap → validation rejection → backfill. A
 *  metric with data (a positive synced count or a last sample) is not empty;
 *  an unknown total (`null`) is treated like zero, never like data. */
fun emptyReasonFor(
    kind: SourceKind,
    availability: HcAvailability,
    sourceEnabled: Boolean,
    typeEnabled: Boolean,
    permissionGranted: Boolean?,
    lastErrorClass: HcErrorClass?,
    backfillPending: Boolean,
    mappingGaps: Int,
    rejected: Int,
    totalSynced: Int?,
    lastSampleAtMs: Long?,
): EmptyReason? {
    val hasData = (totalSynced ?: 0) > 0 || lastSampleAtMs != null
    if (hasData) return null
    if (kind != SourceKind.HEALTH_CONNECT) return EmptyReason.NO_READINGS
    return when {
        availability == HcAvailability.NO_PROVIDER -> EmptyReason.NO_PROVIDER
        availability == HcAvailability.UPDATE_REQUIRED -> EmptyReason.UPDATE_REQUIRED
        !sourceEnabled || !typeEnabled -> EmptyReason.SOURCE_OFF
        availability == HcAvailability.PERMISSION_DENIED ||
            permissionGranted == false ||
            lastErrorClass == HcErrorClass.PERMISSION -> EmptyReason.PERMISSION_DENIED
        mappingGaps > 0 -> EmptyReason.SERVER_UNSUPPORTED
        rejected > 0 -> EmptyReason.SERVER_REJECTED
        backfillPending -> EmptyReason.BACKFILL_PENDING
        else -> EmptyReason.NO_READINGS
    }
}

/** Build the data-quality screen state from the sync snapshot + settings. Pure,
 *  so a JVM test covers the selection with 0/unknown totals and multiple
 *  sources. */
fun buildDataQuality(
    monitor: SyncMonitor,
    settings: SyncSettings,
    nowMs: Long = System.currentTimeMillis(),
): DataQualityState {
    val outcome = monitor.lastOutcome ?: SyncOutcome()
    val sources =
        monitor.sources.map { source ->
            val kind = SourceKind.fromId(source.sourceId)
            val backfillPending = kind == SourceKind.HEALTH_CONNECT && settings.historyImportFromMs != null
            val metrics =
                HcType.entries
                    .filter { type ->
                        if (kind == SourceKind.HEALTH_CONNECT) {
                            type in settings.enabledTypes ||
                                (source.totalSyncedPerType[type] ?: 0) > 0 ||
                                source.lastSampleAt[type] != null
                        } else {
                            (source.totalSyncedPerType[type] ?: 0) > 0 || source.lastSampleAt[type] != null
                        }
                    }.map { type ->
                        val health: HcTypeHealth? = source.typeHealth[type]
                        val mappingGaps = outcome.mappingGapFor(type.code)
                        val rejected = outcome.rejectedFor(type.code)
                        MetricQuality(
                            type = type,
                            enabled = type in settings.enabledTypes,
                            totalSynced = source.totalSyncedPerType[type],
                            lastSampleAtMs = source.lastSampleAt[type],
                            emptyReason =
                                emptyReasonFor(
                                    kind = kind,
                                    availability = source.availability,
                                    sourceEnabled = settings.sourceEnabled[source.sourceId] != false,
                                    typeEnabled = type in settings.enabledTypes,
                                    permissionGranted = health?.permissionGranted,
                                    lastErrorClass = health?.lastErrorClass,
                                    backfillPending = backfillPending,
                                    mappingGaps = mappingGaps,
                                    rejected = rejected,
                                    totalSynced = source.totalSyncedPerType[type],
                                    lastSampleAtMs = source.lastSampleAt[type],
                                ),
                            mappingGaps = mappingGaps,
                            rejected = rejected,
                            possibleDuplicates = outcome.duplicatesFor(type.code),
                        )
                    }
            SourceQuality(
                sourceId = source.sourceId,
                displayName = source.displayName,
                kind = kind,
                availability = source.availability,
                sourceEnabled = settings.sourceEnabled[source.sourceId] != false,
                coverageFromMs = settings.historyCoverageFromMs.takeIf { kind == SourceKind.HEALTH_CONNECT },
                coveragePendingFromMs = settings.historyImportFromMs.takeIf { kind == SourceKind.HEALTH_CONNECT },
                metrics = metrics,
                rejected = outcome.rejectedCount,
                mappingGaps = outcome.mappingGapCount,
                possibleDuplicates = outcome.duplicateCount,
                lastSampleAtMs = source.lastSampleAt.values.maxOrNull(),
            )
        }
    return DataQualityState(sources)
}

/** Server counters for the Sync result warning. Null when there is nothing to
 *  say (so the screen does not draw an empty card). */
fun syncWarning(outcome: SyncOutcome?): SyncWarning? {
    if (outcome == null) return null
    val duplicates = outcome.duplicateCount
    val mappingGaps = outcome.mappingGapCount
    val rejected = outcome.rejectedCount
    if (duplicates == 0 && mappingGaps == 0 && rejected == 0) return null
    return SyncWarning(duplicates = duplicates, mappingGaps = mappingGaps, rejected = rejected)
}

data class SyncWarning(
    val duplicates: Int,
    val mappingGaps: Int,
    val rejected: Int,
)
