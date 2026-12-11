package io.healthassistant.android.work

import io.healthassistant.shared.reminders.QuietHoursWindow
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Instant

/**
 * W2.3.3 + W2.4 — one fire-time decision: inside quiet hours nothing is posted
 * but the due dose is still recorded; outside the window it posts; a
 * security/system kind is never suppressed; the default copy is generic.
 */
class MedicationReminderTickTest {
    private val athens = TimeZone.of("Europe/Athens")

    // 23:00 Athens (UTC+2 in December).
    private val quietNow = Instant.parse("2026-12-11T21:00:00Z")
    private val daytime = Instant.parse("2026-12-11T10:00:00Z")

    private fun window(
        start: String = "22:00",
        end: String = "07:00",
        allow: Set<String> = emptySet(),
    ) = QuietHoursWindow.parse(start, end, athens.id, allow)!!

    @Test
    fun `inside quiet hours nothing is posted but the dose is still recorded`() =
        runBlocking {
            var recorded = false
            var posted = false

            val outcome =
                MedicationReminderTick.run(
                    enabled = true,
                    quietHours = window(),
                    nowMs = quietNow.toEpochMilliseconds(),
                    zone = athens,
                    kindId = "medication",
                    source = "scheduled",
                    recordDue = { recorded = true },
                    post = { posted = true },
                )

            assertTrue("the due occurrence must survive the suppression", recorded)
            assertFalse("no notification inside the quiet window", posted)
            assertTrue(outcome.recordedDue)
            assertFalse(outcome.posted)
        }

    @Test
    fun `outside the window the reminder posts and the dose is recorded`() =
        runBlocking {
            var recorded = false
            var posted = false

            MedicationReminderTick.run(
                enabled = true,
                quietHours = window(),
                nowMs = daytime.toEpochMilliseconds(),
                zone = athens,
                kindId = "medication",
                source = "scheduled",
                recordDue = { recorded = true },
                post = { posted = true },
            )

            assertTrue(recorded)
            assertTrue("a daytime dose is posted", posted)
        }

    @Test
    fun `a security or system kind is never suppressed`() =
        runBlocking {
            listOf("security" to "system", "system" to "system", "clinical" to "clinical").forEach { (kind, source) ->
                var posted = false
                MedicationReminderTick.run(
                    enabled = true,
                    quietHours = window(),
                    nowMs = quietNow.toEpochMilliseconds(),
                    zone = athens,
                    kindId = kind,
                    source = source,
                    recordDue = {},
                    post = { posted = true },
                )
                assertTrue("$kind must be posted during quiet hours", posted)
            }
        }

    @Test
    fun `reminders off records nothing and posts nothing`() =
        runBlocking {
            var recorded = false
            var posted = false

            val outcome =
                MedicationReminderTick.run(
                    enabled = false,
                    quietHours = window(),
                    nowMs = quietNow.toEpochMilliseconds(),
                    zone = athens,
                    kindId = "medication",
                    source = "scheduled",
                    recordDue = { recorded = true },
                    post = { posted = true },
                )

            assertFalse(recorded)
            assertFalse(posted)
            assertFalse(outcome.recordedDue)
        }

    @Test
    fun `the default reminder copy is generic and lock screen secret`() {
        val content =
            ReminderCopy.content(
                showNames = false,
                genericTitle = "Time for a scheduled dose",
                genericBody = "Open Health Assistant to see your medication.",
                specificTitle = "Time to take Aspirin",
                specificBody = "100 mg",
            )

        assertFalse(content.title.contains("Aspirin"))
        assertFalse(content.text.contains("Aspirin"))
        assertTrue(content.visibility == ReminderVisibility.SECRET)
    }

    @Test
    fun `opting in shows the name and allows the lock screen`() {
        val content =
            ReminderCopy.content(
                showNames = true,
                genericTitle = "Time for a scheduled dose",
                genericBody = "Open Health Assistant to see your medication.",
                specificTitle = "Time to take Aspirin",
                specificBody = "100 mg",
            )

        assertTrue(content.title.contains("Aspirin"))
        assertTrue(content.visibility == ReminderVisibility.PUBLIC)
    }
}
