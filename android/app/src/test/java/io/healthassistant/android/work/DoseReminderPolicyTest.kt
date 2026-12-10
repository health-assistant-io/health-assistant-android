package io.healthassistant.android.work

import io.healthassistant.shared.doses.DoseAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * W2.2 fix 1 — the pure snooze-reminder policy. Snooze at 09:00 arms a reminder
 * at 09:30 that still targets the 09:00 occurrence; a later Taken/Skipped cancels
 * the snooze and arms nothing else.
 */
class DoseReminderPolicyTest {
    private val nine = 1_765_357_200_000L
    private val nineThirty = nine + 30 * 60_000L
    private val nineThirtyOne = nineThirty + 60_000L

    @Test
    fun `snooze arms a reminder at snoozed_until for the same occurrence`() {
        val arm = DoseReminderPolicy.snoozeArm(DoseAction.SNOOZED, nine, nineThirty)!!

        assertEquals("the alarm fires at 09:30", nineThirty, arm.fireAtMs)
        assertEquals("but the dose action stays on the 09:00 occurrence", nine, arm.scheduledAtMs)
    }

    @Test
    fun `taken after the snooze fired cancels the snooze and arms nothing further`() {
        // The snooze fired at 09:30; Taken is tapped at 09:31.
        assertTrue(DoseReminderPolicy.cancelsSnooze(DoseAction.TAKEN))
        assertNull(
            "a Taken never arms another reminder at 09:31",
            DoseReminderPolicy.snoozeArm(DoseAction.TAKEN, nine, nineThirtyOne),
        )
    }

    @Test
    fun `skipped also cancels a pending snooze`() {
        assertTrue(DoseReminderPolicy.cancelsSnooze(DoseAction.SKIPPED))
        assertFalse(DoseReminderPolicy.cancelsSnooze(DoseAction.SNOOZED))
    }

    @Test
    fun `a stale snooze reminder does not fire after the occurrence is taken`() {
        // Snooze at 09:00 → an alarm at 09:30.
        val arm = DoseReminderPolicy.snoozeArm(DoseAction.SNOOZED, nine, nineThirty)!!
        assertEquals(nineThirty, arm.fireAtMs)

        // Taken at 09:31: the pending snooze is cancelled and no arm is produced.
        assertTrue(DoseReminderPolicy.cancelsSnooze(DoseAction.TAKEN))
        assertNull(DoseReminderPolicy.snoozeArm(DoseAction.TAKEN, nine, nineThirtyOne))
    }

    @Test
    fun `a failed enqueue keeps the notification so the tap can be retried`() {
        assertFalse(DoseActionDelivery.shouldCancelNotification(enqueued = false))
        assertTrue(DoseActionDelivery.shouldCancelNotification(enqueued = true))
    }

    @Test
    fun `a snooze with no future window arms nothing`() {
        assertNull(DoseReminderPolicy.snoozeArm(DoseAction.SNOOZED, nine, null))
        assertNull(DoseReminderPolicy.snoozeArm(DoseAction.SNOOZED, nine, nine))
    }
}
