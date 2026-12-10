package io.healthassistant.shared.doses

import io.healthassistant.shared.reminders.DoseTime
import io.healthassistant.shared.reminders.MedicationSchedule
import io.healthassistant.shared.reminders.MedicationSchedules
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * W2.2.3 — adherence window maths against a fixed clock: scheduled comes from
 * the schedule (a silent day is missed), taken/skipped from the ledger, PRN is
 * excluded from the denominator, pending is excluded until judged, snooze
 * restarts the grace, and occurrence identity survives zone/DST changes.
 */
class AdherenceTest {
    private val utc = TimeZone.UTC
    private val now = Instant.parse("2026-12-10T12:00:00Z")
    private val schedule =
        MedicationSchedule(
            medicationId = "med-1",
            times = listOf(DoseTime(9, 0)),
            start = LocalDate(2026, 12, 1),
        )

    private fun at(
        day: Int,
        month: Int = 12,
        zone: TimeZone = utc,
        hour: Int = 9,
        minute: Int = 0,
    ): Instant = LocalDate(2026, month, day).atTime(hour, minute).toInstant(zone)

    private fun row(
        scheduledAt: Instant,
        status: DoseAction = DoseAction.TAKEN,
        identityZone: TimeZone = utc,
        localKey: String? = DoseOccurrenceKeys.localKey(scheduledAt, identityZone),
        zoneId: String? = identityZone.id,
        takenAt: Instant = scheduledAt + 5.minutes,
        snoozedUntil: Instant? = null,
        createdAtMs: Long = takenAt.toEpochMilliseconds(),
    ) = LocalDoseRow(
        clientUuid = doseClientUuid("med-1", scheduledAt.toEpochMilliseconds(), status),
        connectionId = CONN,
        medicationId = "med-1",
        scheduledAtMs = scheduledAt.toEpochMilliseconds(),
        scheduledLocalKey = localKey,
        scheduledZoneId = zoneId,
        status = status.wire,
        takenAtMs = takenAt.toEpochMilliseconds().takeIf { status == DoseAction.TAKEN },
        skippedAtMs = takenAt.toEpochMilliseconds().takeIf { status == DoseAction.SKIPPED },
        snoozedUntilMs = snoozedUntil?.toEpochMilliseconds(),
        createdAtMs = createdAtMs,
        updatedAtMs = createdAtMs,
    )

    private fun taken(day: Int) = row(at(day), DoseAction.TAKEN)

    @Test
    fun `all taken over seven days`() {
        val rows = (4..10).map(::taken)

        val summary = DoseAdherence.evaluate(rows, schedule, now, utc, 7)

        assertEquals(7, summary.scheduled)
        assertEquals(7, summary.taken)
        assertEquals(0, summary.skipped)
        assertEquals(0, summary.missed)
        assertEquals(100, summary.percentage)
    }

    @Test
    fun `all missed over seven days when there are no rows`() {
        val summary = DoseAdherence.evaluate(emptyList(), schedule, now, utc, 7)

        assertEquals(7, summary.scheduled)
        assertEquals(0, summary.taken)
        assertEquals(7, summary.missed)
        assertEquals(0, summary.percentage)
    }

    @Test
    fun `mixed taken skipped and missed`() {
        val rows =
            listOf(
                taken(10),
                row(at(9), DoseAction.SKIPPED),
            )

        val summary = DoseAdherence.evaluate(rows, schedule, now, utc, 7)

        assertEquals(7, summary.scheduled)
        assertEquals(1, summary.taken)
        assertEquals(1, summary.skipped)
        assertEquals(5, summary.missed)
        assertEquals(14, summary.percentage)
    }

    @Test
    fun `thirty day window counts thirty occurrences`() {
        val previousMonth = (11..30).map { day -> row(at(day, month = 11), DoseAction.TAKEN) }
        val rows = previousMonth + (1..10).map(::taken)

        val monthStart = schedule.copy(start = LocalDate(2026, 11, 1))
        val summary = DoseAdherence.evaluate(rows, monthStart, now, utc, 30)

        assertEquals(30, summary.scheduled)
        assertEquals(30, summary.taken)
        assertEquals(100, summary.percentage)
    }

    @Test
    fun `prn is excluded from the denominator and the percentage`() {
        val prn = schedule.copy(asNeeded = true)
        val rows = listOf(taken(10), taken(9), taken(1))

        val summary = DoseAdherence.evaluate(rows, prn, now, utc, 7)

        assertEquals("PRN never contributes scheduled doses", 0, summary.scheduled)
        assertEquals("PRN never contributes taken schedule doses", 0, summary.taken)
        assertEquals(2, summary.prnTaken)
        assertNull("PRN has no adherence percentage", summary.percentage)
    }

    @Test
    fun `a future start has no scheduled doses`() {
        val future = schedule.copy(start = LocalDate(2026, 12, 20))

        val summary = DoseAdherence.evaluate(emptyList(), future, now, utc, 7)

        assertEquals(0, summary.scheduled)
        assertEquals(0, summary.missed)
        assertNull("nothing scheduled means no percentage", summary.percentage)
    }

    @Test
    fun `a past end has no scheduled doses`() {
        val finished = schedule.copy(end = LocalDate(2026, 11, 30))

        val summary = DoseAdherence.evaluate(emptyList(), finished, now, utc, 7)

        assertEquals(0, summary.scheduled)
        assertEquals(0, summary.missed)
        assertNull(summary.percentage)
    }

    @Test
    fun `a due-now dose inside grace is pending and excluded from the denominator`() {
        val nineTen = Instant.parse("2026-12-10T09:10:00Z")
        val rows = (4..9).map(::taken)

        val summary = DoseAdherence.evaluate(rows, schedule, nineTen, utc, 7)

        assertEquals("the 09:00 dose is not judged yet", 6, summary.scheduled)
        assertEquals(6, summary.taken)
        assertEquals(1, summary.pending)
        assertEquals(0, summary.missed)
        assertEquals(100, summary.percentage)
    }

    @Test
    fun `a late taken dose after grace is taken not missed`() {
        val rows = listOf(row(at(10), DoseAction.TAKEN, takenAt = Instant.parse("2026-12-10T11:30:00Z")))

        val summary = DoseAdherence.evaluate(rows, schedule, now, utc, 1)

        assertEquals(1, summary.taken)
        assertEquals(0, summary.missed)
    }

    @Test
    fun `a snooze restarts the missed grace`() {
        val snoozed = row(at(10), DoseAction.SNOOZED, snoozedUntil = Instant.parse("2026-12-10T11:00:00Z"))
        val at1130 = Instant.parse("2026-12-10T11:30:00Z")
        val at1201 = Instant.parse("2026-12-10T12:01:00Z")

        val before = DoseAdherence.evaluate(listOf(snoozed), schedule, at1130, utc, 1)
        assertEquals("the server would not have escalated yet", 1, before.pending)
        assertEquals(0, before.missed)

        val after = DoseAdherence.evaluate(listOf(snoozed), schedule, at1201, utc, 1)
        assertEquals(1, after.missed)
        assertEquals(0, after.pending)
    }

    @Test
    fun `a zone change keeps a perfect week taken`() {
        val athens = TimeZone.of("Europe/Athens")
        val losAngeles = TimeZone.of("America/Los_Angeles")
        val rows = (4..10).map { day -> row(at(day, zone = athens), DoseAction.TAKEN, identityZone = athens) }
        val laNow = Instant.parse("2026-12-10T17:30:00Z")

        val summary = DoseAdherence.evaluate(rows, schedule, laNow, losAngeles, 7)

        assertEquals(7, summary.taken)
        assertEquals(0, summary.missed)
        assertEquals(0, summary.unmatched)
        assertEquals(100, summary.percentage)
    }

    @Test
    fun `legacy rows without identity after a zone change are unmatched not missed`() {
        val athens = TimeZone.of("Europe/Athens")
        val losAngeles = TimeZone.of("America/Los_Angeles")
        val rows =
            (4..10).map { day ->
                row(at(day, zone = athens), DoseAction.TAKEN, localKey = null, zoneId = null)
            }

        val summary = DoseAdherence.evaluate(rows, schedule, now, losAngeles, 7)

        assertEquals(0, summary.missed)
        assertEquals("old rows cannot be matched, so they are reported, not guessed", 7, summary.unmatched)
    }

    @Test
    fun `a dst change mid-window keeps identity matched`() {
        val newYork = TimeZone.of("America/New_York")
        val dstNow = Instant.parse("2026-03-10T14:00:00Z")
        val rows =
            (4..10).map { day ->
                row(
                    Instant.parse("2026-03-${day.toString().padStart(2, '0')}T${if (day >= 8) "13" else "14"}:00:00Z"),
                    DoseAction.TAKEN,
                    identityZone = newYork,
                )
            }

        val spring = MedicationSchedule(
            medicationId = "med-1",
            times = listOf(DoseTime(9, 0)),
            start = LocalDate(2026, 3, 1),
        )
        val summary = DoseAdherence.evaluate(rows, spring, dstNow, newYork, 7)

        assertEquals(7, summary.taken)
        assertEquals(0, summary.missed)
    }

    @Test
    fun `a dst gap collapse counts two dose times once`() {
        val newYork = TimeZone.of("America/New_York")
        val gap = MedicationSchedule(
            medicationId = "med-1",
            times = listOf(DoseTime(2, 30), DoseTime(3, 30)),
            start = LocalDate(2026, 3, 8),
        )
        val noon = Instant.parse("2026-03-08T16:00:00Z")

        val summary = DoseAdherence.evaluate(emptyList(), gap, noon, newYork, 1)

        assertEquals(1, summary.missed)
    }

    @Test
    fun `a future occurrence later today is not scheduled yet`() {
        val afternoon = schedule.copy(times = listOf(DoseTime(15, 0)))

        val summary = DoseAdherence.evaluate(emptyList(), afternoon, now, utc, 7)

        assertEquals("today 15:00 has not arrived", 7, summary.scheduled)
        assertEquals(7, summary.missed)
    }

    @Test
    fun `the window edge is half-open`() {
        val nine = Instant.parse("2026-12-10T09:00:00Z")
        val summary = DoseAdherence.evaluate(emptyList(), schedule, nine, utc, 1)

        assertEquals("the dose exactly at the window start is excluded", 0, summary.scheduled)
        assertEquals("only the dose at now remains (inside grace)", 1, summary.pending)
        assertEquals(0, summary.missed)
    }

    @Test
    fun `a stray row before the window cannot hide a real miss`() {
        val rows =
            listOf(
                taken(7),
                taken(8),
                taken(9),
                taken(10),
                row(at(2), DoseAction.TAKEN),
            )

        val summary = DoseAdherence.evaluate(rows, schedule, now, utc, 7)

        assertEquals("4 taken of 7 scheduled", 4, summary.taken)
        assertEquals("the three silent days stay missed", 3, summary.missed)
        assertEquals(0, summary.unmatched)
        assertEquals(57, summary.percentage)
    }

    @Test
    fun `every derived occurrence lands in exactly one bucket`() {
        val fixtures =
            listOf(
                emptyList(),
                (4..10).map(::taken),
                listOf(taken(10), row(at(9), DoseAction.SKIPPED), row(at(2), DoseAction.TAKEN)),
                listOf(row(at(10), DoseAction.SNOOZED, snoozedUntil = Instant.parse("2026-12-10T11:00:00Z"))),
                (4..10).map { day -> row(at(day, zone = TimeZone.of("Europe/Athens")), localKey = null, zoneId = null) },
            )
        val occurrences = MedicationSchedules.occurrencesBetween(utc, schedule, now - 7.days, now).size

        fixtures.forEachIndexed { index, rows ->
            val summary = DoseAdherence.evaluate(rows, schedule, now, utc, 7)
            assertEquals(
                "fixture $index must account for every occurrence",
                occurrences,
                summary.taken + summary.skipped + summary.missed + summary.pending + summary.unmatched,
            )
        }
    }

    @Test
    fun `rows outside the window do not become unmatched`() {
        val rows = listOf(taken(10), taken(1))

        val summary = DoseAdherence.evaluate(rows, schedule, now, utc, 1)

        assertEquals(1, summary.taken)
        assertEquals(0, summary.unmatched)
    }

    @Test
    fun `a re-synced duplicate does not double count`() {
        val first = taken(10)
        val duplicate = first.copy(clientUuid = "duplicate-row")

        val summary = DoseAdherence.evaluate(listOf(first, duplicate), schedule, now, utc, 1)

        assertEquals(1, summary.scheduled)
        assertEquals(1, summary.taken)
    }

    private companion object {
        const val CONN = "conn-1"
    }
}
