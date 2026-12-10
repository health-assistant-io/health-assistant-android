package io.healthassistant.shared.doses

import io.healthassistant.shared.reminders.DoseTime
import io.healthassistant.shared.reminders.MedicationSchedule
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.time.Instant

/**
 * W2.2.3 — the adherence window maths against a fixed clock: scheduled comes
 * from the schedule (a silent day is missed), taken/skipped from the ledger,
 * PRN is excluded from percentages, and the prescription window is respected.
 */
class AdherenceTest {
    private val zone = TimeZone.UTC
    private val now = Instant.parse("2026-12-10T12:00:00Z")
    private val schedule =
        MedicationSchedule(
            medicationId = "med-1",
            times = listOf(DoseTime(9, 0)),
            start = LocalDate(2026, 12, 1),
        )

    private fun row(
        scheduledAtMs: Long,
        status: DoseAction,
        createdAtMs: Long = scheduledAtMs + 300_000L,
    ) =
        LocalDoseRow(
            clientUuid = doseClientUuid("med-1", scheduledAtMs, status),
            connectionId = CONN,
            medicationId = "med-1",
            scheduledAtMs = scheduledAtMs,
            status = status.wire,
            takenAtMs = (scheduledAtMs + 300_000L).takeIf { status == DoseAction.TAKEN },
            skippedAtMs = (scheduledAtMs + 300_000L).takeIf { status == DoseAction.SKIPPED },
            createdAtMs = createdAtMs,
            updatedAtMs = createdAtMs,
        )

    private fun at(day: Int): Long = Instant.parse("2026-12-${day.toString().padStart(2, '0')}T09:00:00Z").toEpochMilliseconds()

    @Test
    fun `all taken over seven days`() {
        val rows = (4..10).map { row(at(it), DoseAction.TAKEN) }

        val summary = DoseAdherence.evaluate(rows, schedule, now, zone, 7)

        assertEquals(7, summary.scheduled)
        assertEquals(7, summary.taken)
        assertEquals(0, summary.skipped)
        assertEquals(0, summary.missed)
        assertEquals(100, summary.percentage)
    }

    @Test
    fun `all missed over seven days when there are no rows`() {
        val summary = DoseAdherence.evaluate(emptyList(), schedule, now, zone, 7)

        assertEquals(7, summary.scheduled)
        assertEquals(0, summary.taken)
        assertEquals(7, summary.missed)
        assertEquals(0, summary.percentage)
    }

    @Test
    fun `mixed taken skipped and missed`() {
        val rows =
            listOf(
                row(at(10), DoseAction.TAKEN),
                row(at(9), DoseAction.SKIPPED),
            )

        val summary = DoseAdherence.evaluate(rows, schedule, now, zone, 7)

        assertEquals(7, summary.scheduled)
        assertEquals(1, summary.taken)
        assertEquals(1, summary.skipped)
        assertEquals(5, summary.missed)
        assertEquals(14, summary.percentage)
    }

    @Test
    fun `thirty day window counts thirty occurrences`() {
        val previousMonth =
            (11..30).map { day ->
                row(Instant.parse("2026-11-${day.toString().padStart(2, '0')}T09:00:00Z").toEpochMilliseconds(), DoseAction.TAKEN)
            }
        val rows = previousMonth + (1..10).map { row(at(it), DoseAction.TAKEN) }

        val monthStart = schedule.copy(start = LocalDate(2026, 11, 1))
        val summary = DoseAdherence.evaluate(rows, monthStart, now, zone, 30)

        assertEquals(30, summary.scheduled)
        assertEquals(30, summary.taken)
        assertEquals(100, summary.percentage)
    }

    @Test
    fun `prn is excluded from the percentage and counts taken doses only`() {
        val prn = schedule.copy(asNeeded = true, times = emptyList())
        val rows = listOf(row(at(10), DoseAction.TAKEN), row(at(9), DoseAction.TAKEN), row(at(1), DoseAction.TAKEN))

        val summary = DoseAdherence.evaluate(rows, prn, now, zone, 7)

        assertEquals(0, summary.scheduled)
        assertEquals(2, summary.prnTaken)
        assertNull("PRN has no adherence percentage", summary.percentage)
    }

    @Test
    fun `a future start has no scheduled doses`() {
        val future = schedule.copy(start = LocalDate(2026, 12, 20))

        val summary = DoseAdherence.evaluate(emptyList(), future, now, zone, 7)

        assertEquals(0, summary.scheduled)
        assertEquals(0, summary.missed)
        assertNull("nothing scheduled means no percentage", summary.percentage)
    }

    @Test
    fun `a past end has no scheduled doses`() {
        val finished = schedule.copy(end = LocalDate(2026, 11, 30))

        val summary = DoseAdherence.evaluate(emptyList(), finished, now, zone, 7)

        assertEquals(0, summary.scheduled)
        assertEquals(0, summary.missed)
        assertNull(summary.percentage)
    }

    @Test
    fun `a dose inside the grace is pending not missed`() {
        val inside =
            schedule.copy(
                times = listOf(DoseTime(11, 30)),
                start = LocalDate(2026, 12, 10),
            )

        val summary = DoseAdherence.evaluate(emptyList(), inside, now, zone, 7)

        assertEquals(1, summary.scheduled)
        assertEquals(0, summary.missed)
        assertEquals(1, summary.pending)
    }

    private companion object {
        const val CONN = "conn-1"
    }
}
