package io.healthassistant.android.work

import org.junit.Assert.assertEquals
import org.junit.Test

/** BUG-006 — the sync-frequency preference drives the periodic worker. */
class SyncSchedulePolicyTest {
    @Test
    fun `each allowed interval schedules periodic work at that cadence`() {
        listOf(15, 30, 60).forEach { minutes ->
            assertEquals(
                PeriodicSyncAction.Schedule(minutes),
                periodicSyncAction(minutes),
            )
        }
    }

    @Test
    fun `manual only cancels the periodic work`() {
        assertEquals(PeriodicSyncAction.Cancel, periodicSyncAction(0))
    }

    @Test
    fun `a negative interval cancels instead of scheduling an invalid period`() {
        assertEquals(PeriodicSyncAction.Cancel, periodicSyncAction(-5))
    }
}
