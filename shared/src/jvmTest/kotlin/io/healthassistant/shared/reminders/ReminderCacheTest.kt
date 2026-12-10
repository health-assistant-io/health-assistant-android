package io.healthassistant.shared.reminders

import kotlinx.datetime.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** W2.1 — the offline schedule cache round-trips, so a reminder still works with
 *  no connection, and a corrupt line is skipped rather than thrown. */
class ReminderCacheTest {
    private val breakfast = DoseTime(8, 0)
    private val dinner = DoseTime(20, 0)

    private fun dose(
        id: String = "med-1",
        name: String = "Metformin",
        dosage: String? = "500 mg",
        schedule: MedicationSchedule = MedicationSchedule(id, times = listOf(breakfast, dinner)),
    ) = ReminderDose(id, name, dosage, schedule)

    @Test
    fun `a full schedule round-trips`() {
        val original =
            dose(
                schedule =
                    MedicationSchedule(
                        medicationId = "med-1",
                        times = listOf(breakfast, dinner),
                        daysOfWeek = setOf(1, 3, 5),
                        anchor = LocalDate(2026, 6, 1),
                    ),
            )

        val decoded = ReminderCache.decode(ReminderCache.encode(listOf(original))).single()

        assertEquals(original, decoded)
    }

    @Test
    fun `interval schedules round-trip with their phase`() {
        val original =
            dose(
                schedule =
                    MedicationSchedule(
                        "med-1",
                        times = listOf(breakfast),
                        everyNDays = 2,
                        anchor = LocalDate(2026, 6, 1),
                    ),
            )

        val decoded = ReminderCache.decode(ReminderCache.encode(listOf(original))).single()

        assertEquals(2, decoded.schedule.everyNDays)
        assertEquals(LocalDate(2026, 6, 1), decoded.schedule.anchor)
        assertEquals(listOf(breakfast), decoded.schedule.times)
    }

    @Test
    fun `the prescription window round-trips so an offline device stops on time`() {
        val original =
            dose(
                schedule =
                    MedicationSchedule(
                        "med-1",
                        times = listOf(breakfast),
                        start = LocalDate(2026, 12, 20),
                        end = LocalDate(2026, 12, 27),
                    ),
            )

        val decoded = ReminderCache.decode(ReminderCache.encode(listOf(original))).single()

        assertEquals(LocalDate(2026, 12, 20), decoded.schedule.start)
        assertEquals(LocalDate(2026, 12, 27), decoded.schedule.end)
    }

    @Test
    fun `an interval without an anchor is never cached`() {
        val drifting = dose(schedule = MedicationSchedule("med-1", times = listOf(breakfast), everyNDays = 2))

        assertEquals("", ReminderCache.encode(listOf(drifting)))
    }

    @Test
    fun `as-needed schedules are never cached`() {
        val prn = dose(schedule = MedicationSchedule("med-1", times = listOf(breakfast), asNeeded = true))

        assertEquals("", ReminderCache.encode(listOf(prn)))
        assertTrue(ReminderCache.decode("").isEmpty())
    }

    @Test
    fun `a corrupt line is skipped, never thrown`() {
        val encoded = ReminderCache.encode(listOf(dose()))
        val decoded = ReminderCache.decode("garbage\n$encoded\n\u001f\u001f")

        assertEquals(listOf("med-1"), decoded.map { it.medicationId })
    }

    @Test
    fun `a separator in the display name cannot break the framing`() {
        val odd = dose(name = "A\u001fB\nC")

        val decoded = ReminderCache.decode(ReminderCache.encode(listOf(odd))).single()

        assertEquals("A B C", decoded.name)
        assertEquals(listOf("med-1"), decoded.medicationId.let { listOf(it) })
    }
}
