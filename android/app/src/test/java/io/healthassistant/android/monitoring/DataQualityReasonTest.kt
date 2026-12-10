package io.healthassistant.android.monitoring

import io.healthassistant.android.R
import io.healthassistant.android.settings.SyncSettings
import io.healthassistant.shared.healthconnect.HcType
import io.healthassistant.shared.source.HcAvailability
import io.healthassistant.shared.source.HcErrorClass
import io.healthassistant.shared.source.HcTypeHealth
import io.healthassistant.shared.sync.OutcomeCount
import io.healthassistant.shared.sync.SyncOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** W1.5 data-quality gate: every empty reason has its own copy, the selection
 *  reuses the W1.1/W1.3 states (no fifth state), Manual never inherits the
 *  Health Connect matrix, and 0/unknown totals are handled without claiming
 *  data exists. */
class DataQualityReasonTest {
    private fun reason(
        kind: SourceKind = SourceKind.HEALTH_CONNECT,
        availability: HcAvailability = HcAvailability.AVAILABLE,
        sourceEnabled: Boolean = true,
        typeEnabled: Boolean = true,
        permissionGranted: Boolean? = true,
        lastErrorClass: HcErrorClass? = null,
        backfillPending: Boolean = false,
        mappingGaps: Int = 0,
        rejected: Int = 0,
        totalSynced: Int? = 0,
        lastSampleAtMs: Long? = null,
    ): EmptyReason? =
        emptyReasonFor(
            kind = kind,
            availability = availability,
            sourceEnabled = sourceEnabled,
            typeEnabled = typeEnabled,
            permissionGranted = permissionGranted,
            lastErrorClass = lastErrorClass,
            backfillPending = backfillPending,
            mappingGaps = mappingGaps,
            rejected = rejected,
            totalSynced = totalSynced,
            lastSampleAtMs = lastSampleAtMs,
        )

    @Test
    fun `the three availability states are the first reasons`() {
        assertEquals(EmptyReason.NO_PROVIDER, reason(availability = HcAvailability.NO_PROVIDER))
        assertEquals(EmptyReason.UPDATE_REQUIRED, reason(availability = HcAvailability.UPDATE_REQUIRED))
        assertEquals(
            EmptyReason.PERMISSION_DENIED,
            reason(availability = HcAvailability.PERMISSION_DENIED, permissionGranted = null),
        )
    }

    @Test
    fun `a per-type grant and a permission read error both mean no permission`() {
        assertEquals(EmptyReason.PERMISSION_DENIED, reason(permissionGranted = false))
        assertEquals(
            EmptyReason.PERMISSION_DENIED,
            reason(permissionGranted = null, lastErrorClass = HcErrorClass.PERMISSION),
        )
    }

    @Test
    fun `disabled source or type is off and outranks a permission failure`() {
        assertEquals(EmptyReason.SOURCE_OFF, reason(sourceEnabled = false))
        assertEquals(EmptyReason.SOURCE_OFF, reason(typeEnabled = false))
        assertEquals(EmptyReason.SOURCE_OFF, reason(sourceEnabled = false, permissionGranted = false))
    }

    @Test
    fun `catalog gaps and validation rejections are separate reasons`() {
        assertEquals(EmptyReason.BACKFILL_PENDING, reason(backfillPending = true))
        assertEquals(EmptyReason.SERVER_UNSUPPORTED, reason(mappingGaps = 2))
        assertEquals(EmptyReason.SERVER_REJECTED, reason(rejected = 2))
        assertEquals(EmptyReason.SERVER_UNSUPPORTED, reason(mappingGaps = 1, rejected = 2))
        assertEquals(EmptyReason.NO_READINGS, reason())
    }

    @Test
    fun `availability and backfill win over server counters`() {
        assertEquals(
            EmptyReason.NO_PROVIDER,
            reason(availability = HcAvailability.NO_PROVIDER, mappingGaps = 1, rejected = 1, backfillPending = true),
        )
        assertEquals(
            EmptyReason.BACKFILL_PENDING,
            reason(backfillPending = true, mappingGaps = 0, rejected = 0),
        )
    }

    @Test
    fun `manual source ignores health connect availability permission and backfill`() {
        assertEquals(
            EmptyReason.NO_READINGS,
            reason(
                kind = SourceKind.MANUAL,
                availability = HcAvailability.NO_PROVIDER,
                permissionGranted = false,
                lastErrorClass = HcErrorClass.PERMISSION,
                backfillPending = true,
            ),
        )
        assertNull(
            reason(
                kind = SourceKind.MANUAL,
                availability = HcAvailability.NO_PROVIDER,
                totalSynced = 1,
            ),
        )
    }

    @Test
    fun `0 and unknown totals are both empty but never claim data`() {
        assertEquals(EmptyReason.NO_READINGS, reason(totalSynced = 0))
        assertEquals(EmptyReason.NO_READINGS, reason(totalSynced = null))
        assertNull(reason(totalSynced = 1))
        assertNull(reason(totalSynced = null, lastSampleAtMs = 1_000))
    }

    @Test
    fun `every reason maps to its own title and body copy`() {
        val copies = EmptyReason.entries.map(::emptyReasonCopy)
        val titles = copies.map { it.titleRes }
        val bodies = copies.map { it.bodyRes }
        assertEquals(EmptyReason.entries.size, titles.toSet().size)
        assertEquals(EmptyReason.entries.size, bodies.toSet().size)
        assertTrue(titles.all { it != 0 })
        assertTrue(bodies.all { it != 0 })
        assertNotEquals(R.string.data_quality_reason_no_provider_title, R.string.data_quality_reason_permission_title)
    }

    @Test
    fun `buildDataQuality keeps a manual source out of the health-connect matrix`() {
        val now = 1_000_000_000_000L
        val hc =
            SourceState(
                sourceId = "health_connect",
                displayName = "Health Connect",
                available = false,
                permissionsGranted = false,
                availability = HcAvailability.NO_PROVIDER,
                totalSyncedPerType = mapOf(HcType.STEPS to 0),
                typeHealth = mapOf(HcType.STEPS to HcTypeHealth(permissionGranted = false)),
            )
        val manual =
            SourceState(
                sourceId = "manual",
                displayName = "Manual Entry",
                available = false,
                permissionsGranted = false,
            )
        val state =
            buildDataQuality(
                monitor = SyncMonitor(sources = listOf(hc, manual)),
                settings =
                    SyncSettings(
                        enabledTypes = setOf(HcType.STEPS, HcType.BLOOD_PRESSURE_SYS),
                        historyImportFromMs = now - 90L * 24 * 60 * 60 * 1000,
                    ),
                nowMs = now,
            )
        val sources = state.sources.associateBy { it.sourceId }
        assertEquals(SourceKind.HEALTH_CONNECT, sources.getValue("health_connect").kind)
        assertEquals(
            EmptyReason.NO_PROVIDER,
            sources
                .getValue("health_connect")
                .metrics
                .first { it.type == HcType.STEPS }
                .emptyReason,
        )
        assertEquals(now - 90L * 24 * 60 * 60 * 1000, sources.getValue("health_connect").coveragePendingFromMs)
        assertEquals(SourceKind.MANUAL, sources.getValue("manual").kind)
        assertTrue(sources.getValue("manual").metrics.isEmpty())
        assertNull(sources.getValue("manual").coveragePendingFromMs)
        assertNull(sources.getValue("manual").coverageFromMs)
    }

    @Test
    fun `buildDataQuality keeps server counters and the last sample per metric`() {
        val now = 1_000_000_000_000L
        val source =
            SourceState(
                sourceId = "health_connect",
                displayName = "Health Connect",
                available = true,
                permissionsGranted = true,
                availability = HcAvailability.AVAILABLE,
                totalSyncedPerType = mapOf(HcType.HEART_RATE to 4, HcType.STEPS to 0),
                lastSampleAt = mapOf(HcType.HEART_RATE to now - 1_000),
            )
        val monitor =
            SyncMonitor(
                sources = listOf(source),
                lastOutcome =
                    SyncOutcome(
                        rejected = listOf(OutcomeCount(HcType.STEPS.code, 2)),
                        mappingGaps = listOf(OutcomeCount(HcType.POWER.code, 3)),
                        possibleDuplicates = listOf(OutcomeCount(HcType.HEART_RATE.code, 1)),
                    ),
            )
        val state =
            buildDataQuality(
                monitor = monitor,
                settings =
                    SyncSettings(
                        enabledTypes = setOf(HcType.HEART_RATE, HcType.STEPS, HcType.POWER),
                    ),
                nowMs = now,
            )
        assertEquals(1, state.sources.size)
        val metrics =
            state.sources
                .single()
                .metrics
                .associateBy { it.type }
        assertNull(metrics.getValue(HcType.HEART_RATE).emptyReason)
        assertEquals(1, metrics.getValue(HcType.HEART_RATE).possibleDuplicates)
        assertEquals(EmptyReason.SERVER_REJECTED, metrics.getValue(HcType.STEPS).emptyReason)
        assertEquals(2, metrics.getValue(HcType.STEPS).rejected)
        assertEquals(EmptyReason.SERVER_UNSUPPORTED, metrics.getValue(HcType.POWER).emptyReason)
        assertEquals(3, metrics.getValue(HcType.POWER).mappingGaps)
    }

    @Test
    fun `a synced metric with an old sample is a gap but an unstamped one is unknown`() {
        val now = 1_000_000_000_000L
        val metric =
            MetricQuality(
                type = HcType.WEIGHT,
                enabled = true,
                totalSynced = 3,
                lastSampleAtMs = now - 3L * 24 * 60 * 60 * 1000,
                emptyReason = null,
                mappingGaps = 0,
                rejected = 0,
                possibleDuplicates = 0,
            )
        assertTrue(metric.isGap(now))
        assertFalse(metric.copy(lastSampleAtMs = null).isGap(now))
    }
}
