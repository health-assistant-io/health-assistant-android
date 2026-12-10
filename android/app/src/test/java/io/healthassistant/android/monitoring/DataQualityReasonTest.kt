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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** W1.5 data-quality gate: every empty reason has its own copy, the selection
 *  reuses the W1.1/W1.3 states (no fifth state), and 0/unknown totals are
 *  handled without claiming data exists. */
class DataQualityReasonTest {
    private fun reason(
        availability: HcAvailability = HcAvailability.AVAILABLE,
        sourceEnabled: Boolean = true,
        typeEnabled: Boolean = true,
        permissionGranted: Boolean? = true,
        lastErrorClass: HcErrorClass? = null,
        backfillPending: Boolean = false,
        serverUnsupported: Int = 0,
        totalSynced: Int? = 0,
        lastSampleAtMs: Long? = null,
    ): EmptyReason? =
        emptyReasonFor(
            availability = availability,
            sourceEnabled = sourceEnabled,
            typeEnabled = typeEnabled,
            permissionGranted = permissionGranted,
            lastErrorClass = lastErrorClass,
            backfillPending = backfillPending,
            serverUnsupported = serverUnsupported,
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
    fun `disabled source or type is off`() {
        assertEquals(EmptyReason.SOURCE_OFF, reason(sourceEnabled = false))
        assertEquals(EmptyReason.SOURCE_OFF, reason(typeEnabled = false))
    }

    @Test
    fun `backfill pending and server counters are distinct reasons`() {
        assertEquals(EmptyReason.BACKFILL_PENDING, reason(backfillPending = true))
        assertEquals(EmptyReason.SERVER_UNSUPPORTED, reason(serverUnsupported = 2))
        assertEquals(EmptyReason.NO_READINGS, reason())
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
                typeHealth = mapOf(HcType.STEPS to HcTypeHealth(permissionGranted = false)),
            )
        val monitor =
            SyncMonitor(
                sources = listOf(source),
                lastOutcome =
                    SyncOutcome(
                        rejected = listOf(OutcomeCount("ha-power", 2)),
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
        assertEquals(EmptyReason.PERMISSION_DENIED, metrics.getValue(HcType.STEPS).emptyReason)
        assertEquals(EmptyReason.SERVER_UNSUPPORTED, metrics.getValue(HcType.POWER).emptyReason)
        assertEquals(3, state.sources.single().rejected + state.sources.single().mappingGaps + state.sources.single().possibleDuplicates)
    }

    @Test
    fun `a synced metric with an old sample is a gap`() {
        val now = 1_000_000_000_000L
        val metric =
            MetricQuality(
                type = HcType.WEIGHT,
                enabled = true,
                totalSynced = 3,
                lastSampleAtMs = now - 3L * 24 * 60 * 60 * 1000,
                emptyReason = null,
                serverUnsupported = 0,
                possibleDuplicates = 0,
            )
        assertTrue(metric.isGap(now))
    }
}
