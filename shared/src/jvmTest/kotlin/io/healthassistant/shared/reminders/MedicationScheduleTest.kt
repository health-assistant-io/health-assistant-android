package io.healthassistant.shared.reminders

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * W2.1 — schedule derivation from the wire `frequency` block. The fixtures are
 * the real FHIR `Timing.repeat` shape `core` returns from `GET /medications`
 * (`{"repeat": {"frequency", "period", "periodUnit", "dayOfWeek", "timeOfDay",
 * "asNeeded"}}`), so this is the contract the device derives from — no trigger
 * API, no local copy of the server's trigger.
 */
class MedicationScheduleTest {
    private fun json(raw: String) = Json.parseToJsonElement(raw)

    @Test
    fun `daily repeat with two times derives two local doses`() {
        val schedule =
            MedicationSchedules.fromFrequency(
                "med-1",
                json("""{"repeat":{"frequency":1,"period":1,"periodUnit":"d","timeOfDay":["08:00","20:00"]}}"""),
            )

        assertEquals(listOf(DoseTime(8, 0), DoseTime(20, 0)), schedule.times)
        assertTrue(schedule.isDaily)
        assertTrue(schedule.hasSchedule)
        assertFalse(schedule.asNeeded)
    }

    @Test
    fun `dayOfWeek repeat derives the ISO weekdays`() {
        val schedule =
            MedicationSchedules.fromFrequency(
                "med-1",
                json(
                    """{"repeat":{"frequency":1,"period":1,"periodUnit":"wk",
                    |"dayOfWeek":["mon","wed","fri"],"timeOfDay":["08:00"]}}""".trimMargin(),
                ),
                startDate = "2026-06-01",
            )

        assertEquals(setOf(1, 3, 5), schedule.daysOfWeek)
        assertEquals(listOf(DoseTime(8, 0)), schedule.times)
        assertNull("a weekday list is not an every-N-days interval", schedule.everyNDays)
    }

    @Test
    fun `every-N-days period derives an interval anchored on the start date`() {
        val schedule =
            MedicationSchedules.fromFrequency(
                "med-1",
                json("""{"repeat":{"frequency":1,"period":2,"periodUnit":"d","timeOfDay":["09:00"]}}"""),
                startDate = "2026-06-01",
            )

        assertEquals(2, schedule.everyNDays)
        assertEquals("2026-06-01", schedule.anchor.toString())
    }

    @Test
    fun `twice a day stays daily because the times carry the count`() {
        val schedule =
            MedicationSchedules.fromFrequency(
                "med-1",
                json("""{"repeat":{"frequency":2,"period":1,"periodUnit":"d","timeOfDay":["08:00","20:00"]}}"""),
            )

        assertNull(schedule.everyNDays)
        assertEquals(2, schedule.times.size)
    }

    @Test
    fun `weekly period without a day list is an every-seven-days interval`() {
        val schedule =
            MedicationSchedules.fromFrequency(
                "med-1",
                json("""{"repeat":{"frequency":1,"period":1,"periodUnit":"wk","timeOfDay":["09:00"]}}"""),
            )

        assertEquals(7, schedule.everyNDays)
    }

    @Test
    fun `as_needed repeat never schedules a reminder`() {
        val schedule =
            MedicationSchedules.fromFrequency(
                "med-1",
                json("""{"repeat":{"asNeeded":true,"timeOfDay":["08:00","20:00"]}}"""),
            )

        assertTrue(schedule.asNeeded)
        assertFalse(schedule.hasSchedule)
        assertTrue(schedule.times.isEmpty())
    }

    @Test
    fun `flat timing shape from an older server is accepted`() {
        val schedule =
            MedicationSchedules.fromFrequency(
                "med-1",
                json("""{"time_of_day":["07:30"],"days_of_week":["tue"],"as_needed":false}"""),
            )

        assertEquals(listOf(DoseTime(7, 30)), schedule.times)
        assertEquals(setOf(2), schedule.daysOfWeek)
    }

    @Test
    fun `flat as_needed is excluded too`() {
        val schedule = MedicationSchedules.fromFrequency("med-1", json("""{"time_of_day":["07:30"],"as_needed":true}"""))

        assertTrue(schedule.asNeeded)
        assertFalse(schedule.hasSchedule)
    }

    @Test
    fun `a month period yields no schedule instead of a wrong daily one`() {
        val schedule =
            MedicationSchedules.fromFrequency(
                "med-1",
                json("""{"repeat":{"frequency":1,"period":1,"periodUnit":"mo","timeOfDay":["09:00"]}}"""),
            )

        assertFalse(schedule.hasSchedule)
    }

    @Test
    fun `missing or null frequency means no schedule`() {
        assertFalse(MedicationSchedules.fromFrequency("med-1", null).hasSchedule)
        assertFalse(MedicationSchedules.fromFrequency("med-1", JsonNull).hasSchedule)
        assertFalse(MedicationSchedules.fromFrequency("med-1", json("""{"repeat":{}}""")).hasSchedule)
    }

    @Test
    fun `times accept the seconds form and drop unparseable entries`() {
        val schedule =
            MedicationSchedules.fromFrequency(
                "med-1",
                json("""{"repeat":{"timeOfDay":["08:00:00","25:00","evening"]}}"""),
            )

        assertEquals(listOf(DoseTime(8, 0)), schedule.times)
    }

    @Test
    fun `times are de-duplicated and sorted`() {
        val schedule =
            MedicationSchedules.fromFrequency(
                "med-1",
                json("""{"repeat":{"timeOfDay":["20:00","08:00","20:00"]}}"""),
            )

        assertEquals(listOf(DoseTime(8, 0), DoseTime(20, 0)), schedule.times)
    }

    @Test
    fun `DoseTime parses and rejects the wire forms`() {
        assertEquals(DoseTime(8, 5), DoseTime.parse("08:05"))
        assertEquals(DoseTime(23, 59), DoseTime.parse("23:59:00"))
        assertNull(DoseTime.parse("8"))
        assertNull(DoseTime.parse("24:00"))
        assertEquals("08:05", DoseTime(8, 5).wire)
    }
}
