package io.healthassistant.shared.healthconnect

import io.healthassistant.bridge.ClientRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthConnectMapperTest {

    @Test
    fun `heart rate maps to LOINC 8867-4 quantitative bpm`() {
        val cr: ClientRecord = HealthConnectMapper.map(
            RawSample(HcType.HEART_RATE, value = 75.0, timestamp = "2026-08-08T10:00:00Z", performer = "Pixel Watch"),
        )
        assertEquals("quantitative", cr.type)
        assertEquals("8867-4", cr.code)
        assertEquals("loinc", cr.codingSystem)
        assertEquals("Heart Rate", cr.name)
        assertEquals(75.0, cr.value!!, 0.0)
        assertEquals("bpm", cr.unit)
        assertEquals("Pixel Watch", cr.performer)
    }

    @Test
    fun `steps use count unit`() {
        val cr = HealthConnectMapper.map(RawSample(HcType.STEPS, value = 12453.0))
        assertEquals("55423-8", cr.code)
        assertEquals("count", cr.unit)
    }

    @Test
    fun `unit override beats default`() {
        val cr = HealthConnectMapper.map(RawSample(HcType.WEIGHT, value = 175.0, unit = "lb"))
        assertEquals("29463-7", cr.code)
        assertEquals("lb", cr.unit)
    }

    @Test
    fun `sleep uses custom coding system to avoid colliding with clinical codes`() {
        val cr = HealthConnectMapper.map(RawSample(HcType.SLEEP_DURATION, value = 412.0))
        assertEquals("custom", cr.codingSystem)
        assertEquals("sleep-duration", cr.code)
    }

    @Test
    fun `byCode round-trips every type`() {
        HcType.entries.forEach { type ->
            assertEquals(type, HcType.byCode(type.code))
        }
        assertNull(HcType.byCode("unknown-code"))
    }

    @Test
    fun `every quantitative type carries its canonical table row`() {
        HcType.entries.filterNot { it.isCategorical }.forEach { type ->
            val cr =
                HealthConnectMapper.map(
                    RawSample(type, value = 1.0, unit = type.defaultUnit),
                )
            assertEquals("quantitative", cr.type)
            assertEquals(type.code, cr.code)
            assertEquals(type.codingSystem, cr.codingSystem)
            assertEquals(type.display, cr.name)
            assertEquals(1.0, cr.value!!, 0.0)
            assertEquals(type.defaultUnit, cr.unit)
            assertNull(cr.valueCodeableConcept)
        }
    }

    @Test
    fun `every categorical type maps to a state concept and never a numeric value`() {
        HcType.entries.filter { it.isCategorical }.forEach { type ->
            val code = firstStateCode(type)
            val cr =
                HealthConnectMapper.map(
                    RawSample(type, valueString = code, value = 42.0),
                )
            assertEquals(RECORD_TYPE_CATEGORICAL, cr.type)
            assertEquals(type.code, cr.code)
            assertEquals(type.codingSystem, cr.codingSystem)
            assertEquals(type.display, cr.name)
            assertNull(cr.value)
            assertNull(cr.valueString)
            assertNull(cr.unit)
            val coding = cr.valueCodeableConcept!!.coding.single()
            assertEquals(STATE_CODING_SYSTEM, coding.system)
            assertEquals(code, coding.code)
            assertTrue(coding.display!!.isNotBlank())
        }
    }

    @Test
    fun `sleep stage maps DEEP to the seeded state code`() {
        val cr =
            HealthConnectMapper.map(
                RawSample(
                    HcType.SLEEP_STAGE,
                    valueString = "DEEP",
                    timestamp = "2026-12-10T01:00:00Z",
                    recordId = "sleep-1",
                    rowTime = "2026-12-10T01:00:00Z",
                ),
            )
        assertEquals("categorical", cr.type)
        val coding = cr.valueCodeableConcept!!.coding.single()
        assertEquals("DEEP", coding.code)
        assertEquals(STATE_CODING_SYSTEM, coding.system)
        assertEquals("Deep sleep", coding.display)
    }

    @Test
    fun `a three-sample series produces three distinct stable external ids`() {
        val samples =
            listOf("2026-12-10T10:00:00Z", "2026-12-10T10:00:05Z", "2026-12-10T10:00:10Z").map { time ->
                RawSample(HcType.HEART_RATE, value = 70.0, recordId = "record-1", rowTime = time)
            }
        val first = HealthConnectMapper.mapAll(samples).mapNotNull { it.externalId }
        val replay = HealthConnectMapper.mapAll(samples).mapNotNull { it.externalId }
        assertEquals(3, first.size)
        assertEquals(3, first.toSet().size)
        assertEquals(first, replay)
    }

    @Test
    fun `systolic and diastolic rows of one reading get different external ids`() {
        val time = "2026-12-10T10:00:00Z"
        val sys =
            HealthConnectMapper.map(
                RawSample(HcType.BLOOD_PRESSURE_SYS, value = 140.0, recordId = "bp-1", rowTime = time),
            )
        val dia =
            HealthConnectMapper.map(
                RawSample(HcType.BLOOD_PRESSURE_DIA, value = 70.0, recordId = "bp-1", rowTime = time),
            )
        assertNotEquals(sys.externalId, dia.externalId)
    }

    @Test
    fun `uuidv5 matches the RFC 4122 DNS-namespace vector`() {
        assertEquals(
            "886313e1-3b8a-5372-9b90-0c9aee199e5d",
            UuidV5.name("6ba7b810-9dad-11d1-80b4-00c04fd430c8", "python.org"),
        )
    }

    private fun firstStateCode(type: HcType): String =
        when (type) {
            HcType.SLEEP_STAGE -> "LIGHT"
            HcType.EXERCISE_SESSION -> "EXERCISE_WALKING"
            HcType.MENSTRUAL_FLOW -> "FLOW_LIGHT"
            else -> error("not categorical: $type")
        }
}
