package io.healthassistant.android.data

import io.healthassistant.shared.doses.DoseAction
import io.healthassistant.shared.doses.LocalDoseRow
import io.healthassistant.shared.doses.SupplyEstimator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * W2.2.4 — the supply estimate: one taken dose consumes one unit since the
 * user's count, skipped/snoozed doses do not, and the threshold reminder fires
 * once per crossing.
 */
class SupplyEstimatorTest {
    private fun row(
        scheduledAtMs: Long,
        status: DoseAction,
        takenAtMs: Long = scheduledAtMs + 60_000L,
    ) = LocalDoseRow(
        clientUuid = "dose-med-1-$scheduledAtMs-${status.wire}",
        connectionId = "conn-1",
        medicationId = "med-1",
        scheduledAtMs = scheduledAtMs,
        status = status.wire,
        takenAtMs = takenAtMs.takeIf { status == DoseAction.TAKEN },
        skippedAtMs = takenAtMs.takeIf { status == DoseAction.SKIPPED },
        snoozedUntilMs = (takenAtMs + 1_800_000L).takeIf { status == DoseAction.SNOOZED },
        createdAtMs = takenAtMs,
        updatedAtMs = takenAtMs,
    )

    @Test
    fun `estimate subtracts taken doses and floors at zero`() {
        assertEquals(12, SupplyEstimator.estimate(20, 8))
        assertEquals(0, SupplyEstimator.estimate(3, 8))
        assertNull("no count means no estimate", SupplyEstimator.estimate(null, 2))
    }

    @Test
    fun `only distinct taken occurrences since the count consume a unit`() {
        val rows =
            listOf(
                row(1_000L, DoseAction.TAKEN, takenAtMs = 1_000L),
                row(2_000L, DoseAction.TAKEN, takenAtMs = 2_000L),
                row(3_000L, DoseAction.SKIPPED),
                row(4_000L, DoseAction.SNOOZED),
                row(500L, DoseAction.TAKEN, takenAtMs = 500L),
            )

        assertEquals(2, SupplyEstimator.takenSince(rows, "med-1", sinceMs = 1_000L))
        assertEquals("another medication is ignored", 0, SupplyEstimator.takenSince(rows, "med-2", 0L))
    }

    @Test
    fun `the threshold fires once when the estimate reaches it`() {
        assertTrue("at the threshold", SupplyEstimator.shouldNotify(estimate = 5, lowThreshold = 5, notifiedAtMs = null))
        assertTrue("below the threshold", SupplyEstimator.shouldNotify(4, 5, null))
        assertFalse("above the threshold", SupplyEstimator.shouldNotify(6, 5, null))
        assertFalse("already reminded once for this crossing", SupplyEstimator.shouldNotify(4, 5, 9_000L))
        assertFalse("no estimate", SupplyEstimator.shouldNotify(null, 5, null))
        assertFalse("no threshold", SupplyEstimator.shouldNotify(4, null, null))
    }
}
