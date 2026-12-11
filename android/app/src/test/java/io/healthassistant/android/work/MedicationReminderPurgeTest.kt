package io.healthassistant.android.work

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A purged/mismatched connection can never fire an armed dose reminder. */
class MedicationReminderPurgeTest {
    @Test
    fun `a reminder fires only for the active connection it was armed for`() {
        assertFalse(MedicationReminderWorker.shouldFire("conn-b", null))
        assertFalse(MedicationReminderWorker.shouldFire("conn-b", "conn-a"))
        assertTrue(MedicationReminderWorker.shouldFire("conn-b", "conn-b"))
    }
}
