package io.healthassistant.android.work

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * W2.1 (medication reminders) — the notification identity. A dose reminder must
 * be replaceable per (medication, dose instant) and never collide with the next
 * dose, so a duplicated worker run cannot stack two notifications and a
 * missed/duplicated tick cannot silently overwrite tomorrow's reminder.
 */
class MedicationReminderSchedulerTest {
    private val nineAm = 1_780_000_000_000L

    @Test
    fun `the same medication and dose instant map to the same notification id`() {
        assertEquals(
            MedicationReminderNotifications.notificationId("med-1", nineAm),
            MedicationReminderNotifications.notificationId("med-1", nineAm),
        )
    }

    @Test
    fun `the next dose of the same medication gets a different id`() {
        assertNotEquals(
            MedicationReminderNotifications.notificationId("med-1", nineAm),
            MedicationReminderNotifications.notificationId("med-1", nineAm + 24 * 60 * 60 * 1000L),
        )
    }

    @Test
    fun `two medications due at the same instant get different ids`() {
        assertNotEquals(
            MedicationReminderNotifications.notificationId("med-1", nineAm),
            MedicationReminderNotifications.notificationId("med-2", nineAm),
        )
    }
}
