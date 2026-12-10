package io.healthassistant.shared.reminders

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * W2.1 — schedule derivation from the stored medication record.
 *
 * The fixtures are the exact shapes the server emits for `GET /medications`:
 * `provider.py::_medication_to_dict` (the ORM dict: `status`, `start_date`,
 * `end_date`, `dosage` as text, `frequency` as the stored FHIR timing) and the
 * FHIR projection in `models/fhir/medication.py::_to_medication_statement`
 * (`dosage: [{"text": …, "asNeededBoolean": …}]`). They are deliberately not
 * hand-invented: the PRN bug was two sides disagreeing about which key holds the
 * flag.
 */
class MedicationScheduleTest {
    private fun json(raw: String) = Json.parseToJsonElement(raw)

    private fun record(
        frequency: String,
        startDate: String? = null,
        endDate: String? = null,
        createdAt: String? = null,
        status: String = "ACTIVE",
        dosage: String = "\"500 mg\"",
        id: String = "med-1",
    ) = json(
        """{"id":"$id","status":"$status","code":{"text":"Metformin"},"dosage":$dosage,
        |"start_date":${startDate?.let { "\"$it\"" } ?: "null"},
        |"end_date":${endDate?.let { "\"$it\"" } ?: "null"},
        |"created_at":${createdAt?.let { "\"$it\"" } ?: "null"},
        |"frequency":$frequency}""".trimMargin(),
    ).jsonObject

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
        assertFalse(schedule.unsupported)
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
    fun `every-N-days period derives an interval phased on the start date`() {
        val schedule = MedicationSchedules.fromRecordJson(record("""{"repeat":{"frequency":1,"period":2,"periodUnit":"d","timeOfDay":["09:00"]}}""", startDate = "2026-06-01"))

        assertEquals(2, schedule.everyNDays)
        assertEquals("2026-06-01", schedule.anchor.toString())
        assertEquals("2026-06-01", schedule.start.toString())
    }

    @Test
    fun `an interval with no start date is phased on created_at`() {
        val schedule =
            MedicationSchedules.fromRecordJson(
                record(
                    """{"repeat":{"frequency":1,"period":2,"periodUnit":"d","timeOfDay":["09:00"]}}""",
                    createdAt = "2026-05-30T21:14:00Z",
                ),
            )

        assertEquals(2, schedule.everyNDays)
        assertEquals("2026-05-30", schedule.anchor.toString())
        assertNull("created_at is a phase anchor, not a prescription start", schedule.start)
    }

    @Test
    fun `an interval with no anchor at all yields no schedule instead of a drifting phase`() {
        val schedule =
            MedicationSchedules.fromRecordJson(
                record("""{"repeat":{"frequency":1,"period":2,"periodUnit":"d","timeOfDay":["09:00"]}}"""),
            )

        assertNull(schedule.everyNDays)
        assertTrue("the UI must say it is unsupported", schedule.unsupported)
        assertFalse(schedule.hasSchedule)
    }

    @Test
    fun `two per week without weekdays is unsupported rather than collapsing to daily`() {
        val schedule =
            MedicationSchedules.fromRecordJson(
                record("""{"repeat":{"frequency":2,"period":1,"periodUnit":"wk","timeOfDay":["09:00"]}}"""),
            )

        assertTrue(schedule.unsupported)
        assertNull(schedule.everyNDays)
        assertFalse(schedule.hasSchedule)
    }

    @Test
    fun `two per week with weekdays uses the days`() {
        val schedule =
            MedicationSchedules.fromRecordJson(
                record(
                    """{"repeat":{"frequency":2,"period":1,"periodUnit":"wk",
                    |"dayOfWeek":["mon","thu"],"timeOfDay":["09:00"]}}""".trimMargin(),
                    startDate = "2026-06-01",
                ),
            )

        assertFalse(schedule.unsupported)
        assertEquals(setOf(1, 4), schedule.daysOfWeek)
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
        assertFalse(schedule.unsupported)
    }

    @Test
    fun `weekly period without a day list is an every-seven-days interval`() {
        val schedule =
            MedicationSchedules.fromRecordJson(
                record(
                    """{"repeat":{"frequency":1,"period":1,"periodUnit":"wk","timeOfDay":["09:00"]}}""",
                    startDate = "2026-06-01",
                ),
            )

        assertEquals(7, schedule.everyNDays)
    }

    @Test
    fun `the stored as_needed beside repeat means PRN, with no times`() {
        // Mirrors what core persists on create/update — `as_needed` sits BESIDE
        // `repeat` inside `frequency`
        // (medication_service.py: `{"repeat": {...}, "as_needed": <bool>}`), and
        // `provider.py::_medication_to_dict` serves that same stored dict back.
        val schedule =
            MedicationSchedules.fromRecordJson(
                record("""{"repeat":{"frequency":1,"period":1,"periodUnit":"d","timeOfDay":["08:00","20:00"]},"as_needed":true}"""),
            )

        assertTrue(schedule.asNeeded)
        assertFalse(schedule.hasSchedule)
        assertTrue(schedule.times.isEmpty())
    }

    @Test
    fun `the FHIR dosage asNeededBoolean also marks PRN`() {
        // `models/fhir/medication.py::_to_medication_statement` projection:
        // `dosage: [{"text": …, "asNeededBoolean": true}]`.
        val schedule =
            MedicationSchedules.fromRecordJson(
                record(
                    """{"repeat":{"frequency":1,"period":1,"periodUnit":"d","timeOfDay":["08:00"]}}""",
                    dosage = """[{"text":"400 mg","asNeededBoolean":true}]""",
                ),
            )

        assertTrue(schedule.asNeeded)
        assertFalse(schedule.hasSchedule)
    }

    @Test
    fun `a non-PRN record is not misread by either shape`() {
        val schedule =
            MedicationSchedules.fromRecordJson(
                record(
                    """{"repeat":{"frequency":1,"period":1,"periodUnit":"d","timeOfDay":["08:00"]},"as_needed":false}""",
                    dosage = """[{"text":"400 mg","asNeededBoolean":false}]""",
                ),
            )

        assertFalse(schedule.asNeeded)
        assertTrue(schedule.hasSchedule)
    }

    @Test
    fun `the bridge body is read per record`() {
        val first = record("""{"repeat":{"timeOfDay":["08:00"]}}""")
        val second = record("""{"repeat":{"asNeeded":true,"timeOfDay":["09:00"]}}""", id = "med-2")
        val body = """{"data":[$first,$second]}"""

        val doses = ReminderRecords.fromBridgeBody(body)

        assertEquals(listOf("med-1", "med-2"), doses.map { it.medicationId })
        assertEquals("Metformin", doses.first().name)
        assertEquals("500 mg", doses.first().dosage)
        assertTrue(doses[0].schedule.hasSchedule)
        assertTrue(doses[1].schedule.asNeeded)
    }

    @Test
    fun `the prescription window is carried onto the schedule`() {
        val schedule =
            MedicationSchedules.fromRecordJson(
                record("""{"repeat":{"timeOfDay":["09:00"]}}""", startDate = "2026-12-20", endDate = "2026-12-27"),
            )

        assertEquals("2026-12-20", schedule.start.toString())
        assertEquals("2026-12-27", schedule.end.toString())
    }

    @Test
    fun `an inactive record never schedules`() {
        val schedule =
            MedicationSchedules.fromRecordJson(
                record("""{"repeat":{"timeOfDay":["09:00"]}}""", status = "STOPPED"),
            )

        assertFalse(schedule.active)
        assertFalse(schedule.hasSchedule)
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

        assertTrue(schedule.unsupported)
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
