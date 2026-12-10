package io.healthassistant.android.work

import io.healthassistant.shared.reminders.DoseTime
import io.healthassistant.shared.reminders.MedicationSchedule
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.time.Instant

/**
 * W2.1 (medication reminders) — what gets armed, and the notification identity.
 *
 * [nextArmedAtMs] is the value the scheduler puts on the WorkManager request and
 * the receiver recomputes after a clock/timezone change, so these assertions are
 * the re-arm math: the armed instant must be the dose's local time **in the
 * current zone**, and must disappear when the prescription window closes.
 */
class MedicationReminderSchedulerTest {
    private val athens = TimeZone.of("Europe/Athens")
    private val california = TimeZone.of("America/Los_Angeles")

    private fun daily(
        vararg times: DoseTime,
        end: LocalDate? = null,
        start: LocalDate? = null,
    ) = MedicationSchedule(
        medicationId = "med-1",
        times = times.toList().sorted(),
        start = start,
        end = end,
    )

    private fun ms(raw: String) = Instant.parse(raw).toEpochMilliseconds()

    @Test
    fun `the armed instant is the next 09_00 local dose in Athens`() {
        val armed = nextArmedAtMs(ms("2026-06-01T05:00:00Z"), athens, daily(DoseTime(9, 0)))!!

        assertEquals(ms("2026-06-01T06:00:00Z"), armed)
    }

    @Test
    fun `a timezone change re-arms the same schedule to the new local 09_00`() {
        val now = ms("2026-06-01T05:00:00Z")
        val schedule = daily(DoseTime(9, 0))

        val inAthens = nextArmedAtMs(now, athens, schedule)!!
        val inCalifornia = nextArmedAtMs(now, california, schedule)!!

        assertNotEquals("the armed instant must move with the zone", inAthens, inCalifornia)
        assertEquals(
            "09:00 in the new zone",
            9,
            Instant.fromEpochMilliseconds(inCalifornia).toLocalDateTime(california).hour,
        )
        assertEquals("09:00 in the old zone", 9, Instant.fromEpochMilliseconds(inAthens).toLocalDateTime(athens).hour)
    }

    @Test
    fun `an ended prescription arms nothing`() {
        val armed = nextArmedAtMs(ms("2026-06-06T04:00:00Z"), athens, daily(DoseTime(9, 0), end = LocalDate(2026, 6, 5)))

        assertNull("no work should be armed after the course ends", armed)
    }

    @Test
    fun `a future prescription arms its first real dose, not today`() {
        val armed = nextArmedAtMs(ms("2026-12-10T05:00:00Z"), athens, daily(DoseTime(9, 0), start = LocalDate(2026, 12, 20)))!!

        assertEquals(ms("2026-12-20T07:00:00Z"), armed)
    }

    @Test
    fun `the same medication and dose instant map to the same notification id`() {
        assertEquals(
            MedicationReminderNotifications.notificationId("med-1", ms("2026-06-01T06:00:00Z")),
            MedicationReminderNotifications.notificationId("med-1", ms("2026-06-01T06:00:00Z")),
        )
    }

    @Test
    fun `the next dose of the same medication gets a different id`() {
        assertNotEquals(
            MedicationReminderNotifications.notificationId("med-1", ms("2026-06-01T06:00:00Z")),
            MedicationReminderNotifications.notificationId("med-1", ms("2026-06-02T06:00:00Z")),
        )
    }

    @Test
    fun `two medications due at the same instant get different ids`() {
        assertNotEquals(
            MedicationReminderNotifications.notificationId("med-1", ms("2026-06-01T06:00:00Z")),
            MedicationReminderNotifications.notificationId("med-2", ms("2026-06-01T06:00:00Z")),
        )
    }
}
