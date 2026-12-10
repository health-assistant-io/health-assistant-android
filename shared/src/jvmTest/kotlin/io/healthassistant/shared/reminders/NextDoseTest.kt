package io.healthassistant.shared.reminders

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Instant

/**
 * W2.1 — the next-dose calculation in the resolved IANA zone. The DoD is "09:00
 * fires at 09:00 in Athens and in California" and "a DST transition produces
 * exactly one reminder"; both are pure timezone properties, so they are CI tests.
 */
class NextDoseTest {
    private val athens = TimeZone.of("Europe/Athens")
    private val california = TimeZone.of("America/Los_Angeles")

    private fun daily(
        vararg times: DoseTime,
        id: String = "med-1",
        everyNDays: Int? = null,
        anchor: LocalDate? = null,
        asNeeded: Boolean = false,
        start: LocalDate? = null,
        end: LocalDate? = null,
        active: Boolean = true,
        unsupported: Boolean = false,
    ) = MedicationSchedule(
        medicationId = id,
        times = times.toList().sorted(),
        everyNDays = everyNDays,
        anchor = anchor,
        asNeeded = asNeeded,
        start = start,
        end = end,
        active = active,
        unsupported = unsupported,
    )

    private fun instant(raw: String) = Instant.parse(raw)

    @Test
    fun `nine in the morning stays nine in Athens and in California`() {
        val schedule = daily(DoseTime(9, 0))

        val athensNext = MedicationSchedules.nextDose(instant("2026-06-01T04:00:00Z"), athens, schedule)!!
        val californiaNext = MedicationSchedules.nextDose(instant("2026-06-01T14:00:00Z"), california, schedule)!!

        assertEquals(9, athensNext.time.toLocalDateTime(athens).hour)
        assertEquals(9, californiaNext.time.toLocalDateTime(california).hour)
        val tenHours = 10 * 60 * 60 * 1000L
        assertEquals(
            "the same wall clock is 10 h apart in June",
            tenHours,
            californiaNext.time.toEpochMilliseconds() - athensNext.time.toEpochMilliseconds(),
        )
    }

    @Test
    fun `a passed dose rolls to tomorrow at the same local time`() {
        val schedule = daily(DoseTime(9, 0))
        val now = instant("2026-06-01T07:00:00Z")

        val next = MedicationSchedules.nextDose(now, athens, schedule)!!

        assertEquals(LocalDate(2026, 6, 2), next.date)
        assertEquals(9, next.time.toLocalDateTime(athens).hour)
    }

    @Test
    fun `the next dose is strictly after now`() {
        val schedule = daily(DoseTime(9, 0))
        val now = instant("2026-06-01T06:00:00Z")

        val next = MedicationSchedules.nextDose(now, athens, schedule)!!

        assertTrue(next.time > now)
        assertEquals(LocalDate(2026, 6, 2), next.date)
    }

    @Test
    fun `a spring-forward DST transition produces exactly one reminder per day`() {
        val schedule = daily(DoseTime(3, 30))
        val days = remindersAcross(instant("2026-03-26T12:00:00Z"), athens, schedule, count = 6)

        assertOnePerDay(days)
        assertEquals("03:30 is preserved on the days the clock is stable", 3, days.first().time.toLocalDateTime(athens).hour)
    }

    @Test
    fun `a fall-back DST transition produces exactly one reminder per day`() {
        val schedule = daily(DoseTime(3, 30))
        val days = remindersAcross(instant("2026-10-22T12:00:00Z"), athens, schedule, count = 6)

        assertOnePerDay(days)
    }

    @Test
    fun `an interval schedule skips the days in between`() {
        val schedule = daily(DoseTime(9, 0), everyNDays = 2, anchor = LocalDate(2026, 6, 1))
        // 09:30 local on the anchor day: already past today's dose. A daily
        // schedule would answer 06-02; the every-2-days phase must answer 06-03.
        val now = instant("2026-06-01T06:30:00Z")

        val next = MedicationSchedules.nextDose(now, athens, schedule)!!

        assertEquals(LocalDate(2026, 6, 3), next.date)
    }

    @Test
    fun `no dose fires before the prescription start date`() {
        val schedule = daily(DoseTime(9, 0), start = LocalDate(2026, 12, 20))

        val next = MedicationSchedules.nextDose(instant("2026-12-10T05:00:00Z"), athens, schedule)!!

        assertEquals(LocalDate(2026, 12, 20), next.date)
        assertEquals(9, next.time.toLocalDateTime(athens).hour)
    }

    @Test
    fun `no dose fires after the prescription end date`() {
        val schedule = daily(DoseTime(9, 0), end = LocalDate(2026, 6, 5))

        assertNull("a finished course never reminds", MedicationSchedules.nextDose(instant("2026-06-06T04:00:00Z"), athens, schedule))
    }

    @Test
    fun `the end date itself is still a dose day`() {
        val schedule = daily(DoseTime(9, 0), end = LocalDate(2026, 6, 5))

        val next = MedicationSchedules.nextDose(instant("2026-06-05T04:00:00Z"), athens, schedule)!!

        assertEquals(LocalDate(2026, 6, 5), next.date)
    }

    @Test
    fun `an inactive record never produces a next dose`() {
        assertNull(
            MedicationSchedules.nextDose(
                instant("2026-06-01T04:00:00Z"),
                athens,
                daily(DoseTime(9, 0), active = false),
            ),
        )
    }

    @Test
    fun `an unsupported shape never produces a next dose`() {
        assertNull(
            MedicationSchedules.nextDose(
                instant("2026-06-01T04:00:00Z"),
                athens,
                daily(DoseTime(9, 0), unsupported = true),
            ),
        )
    }

    @Test
    fun `weekday schedules pick the next matching day`() {
        val schedule = daily(DoseTime(9, 0)).copy(daysOfWeek = setOf(1))
        val wednesday = instant("2026-06-03T07:00:00Z")

        val next = MedicationSchedules.nextDose(wednesday, athens, schedule)!!

        assertEquals(LocalDate(2026, 6, 8), next.date)
    }

    @Test
    fun `as_needed never produces a next dose`() {
        assertNull(MedicationSchedules.nextDose(instant("2026-06-01T04:00:00Z"), athens, daily(DoseTime(9, 0), asNeeded = true)))
    }

    @Test
    fun `a schedule without times never produces a next dose`() {
        assertNull(MedicationSchedules.nextDose(instant("2026-06-01T04:00:00Z"), athens, daily()))
    }

    @Test
    fun `the zone resolver prefers user then tenant then device`() {
        assertEquals(athens, resolveReminderZone("Europe/Athens", "America/Los_Angeles", "Europe/Berlin"))
        assertEquals(california, resolveReminderZone(null, "America/Los_Angeles", "Europe/Berlin"))
        assertEquals(california, resolveReminderZone("Not/AZone", "America/Los_Angeles", "Europe/Berlin"))
        assertEquals(TimeZone.of("Europe/Berlin"), resolveReminderZone(null, null, "Europe/Berlin"))
        assertEquals(
            "a missing device id still yields a usable zone",
            TimeZone.currentSystemDefault().id,
            resolveReminderZone(null, null, null).id,
        )
    }

    @Test
    fun `the due occurrence is the most recent at or before now, not the next`() {
        val schedule = daily(DoseTime(9, 0))
        // 10:30 Athens on 2026-06-01 (UTC+3) — the 09:00 dose has passed.
        val now = instant("2026-06-01T07:30:00Z")

        val due = MedicationSchedules.mostRecentDose(now, athens, schedule)!!
        val next = MedicationSchedules.nextDose(now, athens, schedule)!!

        assertEquals("the action targets today's 09:00, not tomorrow", LocalDate(2026, 6, 1), due.date)
        assertEquals(9, due.time.toLocalDateTime(athens).hour)
        assertEquals("the next dose really is tomorrow", LocalDate(2026, 6, 2), next.date)
    }

    @Test
    fun `twice daily picks the latest past dose and refuses a previous cycle`() {
        val schedule = daily(DoseTime(9, 0), DoseTime(21, 0))

        // 22:00 Athens → the 21:00 dose is the one that was due.
        val late = MedicationSchedules.mostRecentDose(instant("2026-06-01T19:00:00Z"), athens, schedule)!!
        assertEquals(21, late.time.toLocalDateTime(athens).hour)
        assertEquals(LocalDate(2026, 6, 1), late.date)

        // 10:30 Athens → the 09:00 dose.
        val morning = MedicationSchedules.mostRecentDose(instant("2026-06-01T07:30:00Z"), athens, schedule)!!
        assertEquals(9, morning.time.toLocalDateTime(athens).hour)

        // 08:00 Athens → yesterday's 21:00 is outside the 6 h window; no action.
        assertNull(MedicationSchedules.mostRecentDose(instant("2026-06-01T05:00:00Z"), athens, schedule))
    }

    private fun remindersAcross(
        start: Instant,
        zone: TimeZone,
        schedule: MedicationSchedule,
        count: Int,
    ): List<NextDose> {
        val out = mutableListOf<NextDose>()
        var now = start
        repeat(count) {
            val next = MedicationSchedules.nextDose(now, zone, schedule)!!
            out += next
            now = next.time
        }
        return out
    }

    private fun assertOnePerDay(days: List<NextDose>) {
        assertEquals("no date repeats", days.size, days.map { it.date }.distinct().size)
        assertTrue("instants strictly increase", days.zipWithNext().all { (a, b) -> a.time < b.time })
        assertTrue("every consecutive date is one day apart", days.zipWithNext().all { (a, b) -> a.date.plus(1, DateTimeUnit.DAY) == b.date })
    }
}
