package io.healthassistant.android.work

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** W2.4 — the medication toggle always refreshes the server capability, and
 *  only enabling re-arms while only disabling cancels local work. */
class MedicationReminderToggleTest {
    private val events = mutableListOf<String>()

    @Test
    fun `enabling refreshes the capability and re-arms the schedule`() =
        runBlocking {
            MedicationReminderToggle.apply(
                enabled = true,
                setEnabled = { events += "set:$it" },
                requestResync = { events += "resync" },
                cancelLocal = { events += "cancel" },
                refreshCapability = {
                    events += "capability"
                    true
                },
                scheduleRetry = { events += "retry" },
            )

            assertEquals(listOf("set:true", "resync", "capability"), events)
        }

    @Test
    fun `disabling refreshes the capability and cancels local work`() =
        runBlocking {
            MedicationReminderToggle.apply(
                enabled = false,
                setEnabled = { events += "set:$it" },
                requestResync = { events += "resync" },
                cancelLocal = { events += "cancel" },
                refreshCapability = {
                    events += "capability"
                    true
                },
                scheduleRetry = { events += "retry" },
            )

            assertEquals(listOf("set:false", "cancel", "capability"), events)
        }

    @Test
    fun `a failed capability refresh schedules a retry`() =
        runBlocking {
            MedicationReminderToggle.apply(
                enabled = true,
                setEnabled = { events += "set:$it" },
                requestResync = { events += "resync" },
                cancelLocal = { events += "cancel" },
                refreshCapability = {
                    events += "capability"
                    false
                },
                scheduleRetry = { events += "retry" },
            )

            assertEquals(listOf("set:true", "resync", "capability", "retry"), events)
        }
}
