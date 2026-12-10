package io.healthassistant.shared.source

import io.healthassistant.shared.healthconnect.HcType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * BUG-032 regression: steps/distance/calories are daily aggregates, so two apps
 * reporting the same activity for one day must not be summed.
 */
class DailyAggregationTest {
    private val day1Start = "2026-12-09T00:00:00Z".toMs()
    private val day1End = "2026-12-10T00:00:00Z".toMs()
    private val day2End = "2026-12-11T00:00:00Z".toMs()

    private fun total(
        value: Double,
        start: Long = day1Start,
        end: Long = day1End,
        source: String? = null,
        type: HcType = HcType.STEPS,
    ) = DailyTotal(
        hcType = type,
        value = value,
        unit = type.defaultUnit,
        startMs = start,
        endMs = end,
        source = source,
    )

    @Test
    fun `two apps reporting the same steps yield one daily total, not their sum`() {
        val samples =
            DailyAggregation.toSamples(
                listOf(
                    total(1_000.0, source = "com.example.watch"),
                    total(1_000.0, source = "com.example.phone"),
                ),
            )

        assertEquals(1, samples.size)
        assertEquals(1_000.0, samples.single().value!!, 0.0)
    }

    @Test
    fun `the per-source breakdown stays available for the data-quality view`() {
        val resolved =
            DailyAggregation.resolve(
                listOf(
                    total(1_000.0, source = "com.example.watch"),
                    total(1_200.0, source = "com.example.phone"),
                ),
            )

        assertEquals(1, resolved.size)
        assertEquals(1_200.0, resolved.single().value, 0.0)
        assertEquals(
            mapOf("com.example.watch" to 1_000.0, "com.example.phone" to 1_200.0),
            resolved.single().sources,
        )
    }

    @Test
    fun `one sample per local day, timestamped at the period end`() {
        val samples =
            DailyAggregation.toSamples(
                listOf(
                    total(800.0, start = day1Start, end = day1End),
                    total(900.0, start = day1End, end = day2End),
                ),
            )

        assertEquals(2, samples.size)
        assertEquals("2026-12-10T00:00:00Z", samples[0].timestamp)
        assertEquals("2026-12-11T00:00:00Z", samples[1].timestamp)
        assertEquals(800.0, samples[0].value!!, 0.0)
        assertEquals(900.0, samples[1].value!!, 0.0)
    }

    @Test
    fun `an empty or zero-total day emits no sample`() {
        assertTrue(DailyAggregation.toSamples(emptyList()).isEmpty())
        assertTrue(DailyAggregation.toSamples(listOf(total(0.0))).isEmpty())
    }

    @Test
    fun `a repeated read of the same day is de-duplicated`() {
        val samples =
            DailyAggregation.toSamples(
                listOf(
                    total(1_000.0),
                    total(1_000.0),
                ),
            )

        assertEquals(1, samples.size)
        assertEquals(1_000.0, samples.single().value!!, 0.0)
    }

    private fun String.toMs(): Long = kotlin.time.Instant.parse(this).toEpochMilliseconds()
}
