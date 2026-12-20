package io.healthassistant.shared.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CgmAnalyticsParserTest {
    @Test
    fun `golden fixture parses into the analytics model`() {
        val analytics = CgmAnalyticsParser.parse(fixture())
        assertEquals(1, analytics.schemaVersion)
        assertEquals("patient-1", analytics.patientId)
        assertEquals("2026-12-07T00:00:00Z", analytics.window.start)
        assertEquals("2026-12-21T00:00:00Z", analytics.window.end)
        assertEquals(14, analytics.window.days)
        assertEquals("Europe/Athens", analytics.window.timezone)
        assertEquals(listOf("2339-0"), analytics.source.biomarkerCodes)
        assertEquals(listOf("blood-glucose"), analytics.source.biomarkerSlugs)
        assertEquals(4032, analytics.source.readings)
        assertEquals(3, analytics.source.skippedReadings)
        assertEquals("2026-12-07T00:05:00Z", analytics.source.firstReadingAt)
        assertEquals("2026-12-20T23:55:00Z", analytics.source.lastReadingAt)
        assertEquals("mg/dL", analytics.unit)
        assertEquals(54.0, analytics.thresholds.veryLow, 0.0)
        assertEquals(70.0, analytics.thresholds.low, 0.0)
        assertEquals(180.0, analytics.thresholds.high, 0.0)
        assertEquals(250.0, analytics.thresholds.veryHigh, 0.0)
        assertEquals("mg/dL", analytics.thresholds.unit)
        val metrics = analytics.metrics!!
        assertEquals(142.5, metrics.meanGlucose, 0.0)
        assertEquals(41.2, metrics.standardDeviation!!, 0.0)
        assertEquals(28.9, metrics.coefficientOfVariationPercent!!, 0.0)
        assertEquals(6.7, metrics.gmi.percent, 0.0)
        assertTrue(metrics.gmi.reliable)
        assertEquals(14, metrics.gmi.days)
        assertEquals(68.4, metrics.timeInRange.percent, 0.0)
        assertEquals(984.96, metrics.timeInRange.minutesPerDay, 0.0)
        assertEquals(54.0, metrics.timeBelowRange.veryLow.threshold, 0.0)
        assertEquals(1.2, metrics.timeBelowRange.veryLow.percent, 0.0)
        assertEquals(70.0, metrics.timeBelowRange.low.threshold, 0.0)
        assertEquals(4.8, metrics.timeBelowRange.low.percent, 0.0)
        assertEquals(180.0, metrics.timeAboveRange.high.threshold, 0.0)
        assertEquals(26.8, metrics.timeAboveRange.high.percent, 0.0)
        assertEquals(250.0, metrics.timeAboveRange.veryHigh.threshold, 0.0)
        assertEquals(5.1, metrics.timeAboveRange.veryHigh.percent, 0.0)
        assertEquals(2, metrics.burden.hypo.below54.episodes)
        assertEquals(5, metrics.burden.hypo.below70.episodes)
        assertEquals(18, metrics.burden.hyper.above180.episodes)
        assertEquals(4, metrics.burden.hyper.above250.episodes)
        assertTrue(analytics.agp.available)
        assertNull(analytics.agp.reason)
        assertEquals(5, analytics.agp.minimumDays)
        assertEquals(70.0, analytics.agp.minimumCoveragePercent, 0.0)
        assertEquals(14, analytics.agp.daysWithData)
        assertEquals(78.5, analytics.agp.coveragePercent, 0.0)
        assertEquals(48, analytics.agp.bins.size)
        assertEquals(0, analytics.agp.bins.first().startMinute)
        assertEquals(1440, analytics.agp.bins.last().endMinute)
        assertNull(analytics.agp.bins[3].p50)
        assertNull(analytics.agp.bins[3].p10)
        assertNull(analytics.agp.bins[3].mean)
        assertEquals(0, analytics.agp.bins[3].count)
        assertTrue(analytics.agp.bins.first().p50 != null)
        assertEquals(4032, analytics.quality.readings)
        assertEquals(3, analytics.quality.skippedReadings)
        assertEquals(14, analytics.quality.daysWithData)
        assertEquals(14, analytics.quality.daysInWindow)
        assertEquals(78.5, analytics.quality.coveragePercent, 0.0)
        assertEquals("Europe/Athens", analytics.quality.timezone)
        assertEquals(
            "Informational summary statistics from stored glucose readings, not a diagnosis or treatment recommendation.",
            analytics.disclaimer,
        )
    }

    @Test
    fun `unknown fields are tolerated at every object level`() {
        val extended =
            fixture()
                .replaceFirst("\"schemaVersion\": 1,", "\"schemaVersion\": 1,\n  \"futureTop\": {\"x\": [1, 2]},")
                .replaceFirst("\"unit\": \"mg/dL\",", "\"unit\": \"mg/dL\",\n    \"futureThreshold\": true,")
                .replaceFirst("\"meanGlucose\": 142.5,", "\"meanGlucose\": 142.5,\n    \"futureMetric\": \"x\",")
                .replaceFirst("\"days\": 14,", "\"days\": 14,\n      \"futureGmi\": 1,")
                .replaceFirst("\"episodes\": 2", "\"episodes\": 2,\n        \"futureBurden\": null")
                .replaceFirst("\"available\": true,", "\"available\": true,\n    \"futureAgp\": [],")
                .replaceFirst("\"count\": 40,", "\"count\": 40,\n        \"futureBin\": {},")
                .replaceFirst("\"readings\": 4032,", "\"readings\": 4032,\n    \"futureQuality\": 0,")
        val analytics = CgmAnalyticsParser.parse(extended)
        assertEquals(142.5, analytics.metrics!!.meanGlucose, 0.0)
        assertEquals(48, analytics.agp.bins.size)
        assertEquals(4032, analytics.quality.readings)
    }

    @Test
    fun `null standard deviation and cv stay null`() {
        val analytics =
            CgmAnalyticsParser.parse(
                fixture()
                    .replace("\"standardDeviation\": 41.2", "\"standardDeviation\": null")
                    .replace("\"coefficientOfVariationPercent\": 28.9", "\"coefficientOfVariationPercent\": null"),
            )
        assertNull(analytics.metrics!!.standardDeviation)
        assertNull(analytics.metrics!!.coefficientOfVariationPercent)
        assertEquals(142.5, analytics.metrics!!.meanGlucose, 0.0)
    }

    @Test
    fun `metrics null and insufficient agp are valid no-data answers`() {
        val analytics =
            CgmAnalyticsParser.parse(
                minimalJson(
                    metrics = "null",
                    agp =
                        """{"available":false,"reason":"insufficient_days","minimumDays":5,
                        "minimumCoveragePercent":70,"daysWithData":2,"coveragePercent":40.5,"bins":[]}""",
                ),
            )
        assertNull(analytics.metrics)
        assertFalse(analytics.agp.available)
        assertEquals("insufficient_days", analytics.agp.reason)
        assertEquals(5, analytics.agp.minimumDays)
        assertEquals(70.0, analytics.agp.minimumCoveragePercent, 0.0)
        assertEquals(2, analytics.agp.daysWithData)
        assertEquals(40.5, analytics.agp.coveragePercent, 0.0)
        assertTrue(analytics.agp.bins.isEmpty())
    }

    @Test
    fun `invalid bin rows are skipped without dropping the rest`() {
        val analytics =
            CgmAnalyticsParser.parse(
                fixture()
                    .replaceFirst(
                        "\"bins\": [",
                        "\"bins\": [\n      {\"startMinute\": \"bad\"},\n      \"junk\",",
                    ),
            )
        assertEquals(48, analytics.agp.bins.size)
    }

    @Test
    fun `oversized response is rejected as too large before parsing`() {
        val error =
            runCatching { CgmAnalyticsParser.parse(" ".repeat(CGM_ANALYTICS_MAX_BYTES + 1)) }
                .exceptionOrNull() as CgmAnalyticsException
        assertEquals(CgmAnalyticsUnavailableReason.TOO_LARGE, error.reason)
    }

    @Test
    fun `malformed documents and bad required fields are typed malformed`() {
        listOf(
            "{not json",
            "[]",
            "{\"schemaVersion\":1}",
            minimalJson().replace("\"schemaVersion\":1", "\"schemaVersion\":2"),
            minimalJson().replace("\"schemaVersion\":1", "\"schemaVersion\":\"1\""),
            minimalJson(unit = "\"\""),
            minimalJson().replace("\"thresholds\":{\"veryLow\":54", "\"thresholds\":null,\"x\":{\"veryLow\":54"),
            minimalJson(metrics = "{\"meanGlucose\":142.5}"),
            minimalJson(metrics = "\"bad\""),
            minimalJson(agp = "{\"available\":true,\"bins\":[]}"),
            minimalJson(agp = "{\"available\":false,\"bins\":{}}"),
        ).forEach { source ->
            val error =
                runCatching { CgmAnalyticsParser.parse(source) }
                    .exceptionOrNull() as CgmAnalyticsException
            assertEquals(source.take(80), CgmAnalyticsUnavailableReason.MALFORMED, error.reason)
        }
    }

    private fun fixture(): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream("fixtures/cgm_analytics.json")) {
            "shared cgm analytics fixture is missing"
        }.use { it.readBytes().decodeToString() }

    private fun minimalJson(
        unit: String = "\"mg/dL\"",
        metrics: String =
            """{"meanGlucose":120.0,"standardDeviation":20.0,"coefficientOfVariationPercent":16.7,
            "gmi":{"percent":6.2,"reliable":false,"days":5,"formula":"f"},
            "timeInRange":{"percent":80.0,"minutesPerDay":1152.0},
            "timeBelowRange":{
              "veryLow":{"threshold":54,"percent":0.0,"minutesPerDay":0.0},
              "low":{"threshold":70,"percent":1.0,"minutesPerDay":14.4}},
            "timeAboveRange":{
              "high":{"threshold":180,"percent":19.0,"minutesPerDay":273.6},
              "veryHigh":{"threshold":250,"percent":1.0,"minutesPerDay":14.4}},
            "burden":{
              "hypo":{
                "below54":{"percent":0.0,"minutesPerDay":0.0,"episodes":0},
                "below70":{"percent":1.0,"minutesPerDay":14.4,"episodes":1}},
              "hyper":{
                "above180":{"percent":19.0,"minutesPerDay":273.6,"episodes":4},
                "above250":{"percent":1.0,"minutesPerDay":14.4,"episodes":1}}}}""",
        agp: String =
            """{"available":false,"reason":"insufficient_days","minimumDays":5,
            "minimumCoveragePercent":70,"daysWithData":3,"coveragePercent":50.0,"bins":[]}""",
    ): String =
        """
        {
          "schemaVersion":1,
          "patientId":"patient-1",
          "window":{"start":"2026-12-10T00:00:00Z","end":"2026-12-17T00:00:00Z","days":7,"timezone":"UTC"},
          "source":{"biomarkerCodes":["2339-0"],"biomarkerSlugs":["blood-glucose"],
            "readings":100,"skippedReadings":0,"firstReadingAt":null,"lastReadingAt":null},
          "unit":$unit,
          "thresholds":{"veryLow":54,"low":70,"high":180,"veryHigh":250,"unit":"mg/dL"},
          "metrics":$metrics,
          "agp":$agp,
          "quality":{"readings":100,"skippedReadings":0,"daysWithData":3,"daysInWindow":7,
            "coveragePercent":50.0,"firstReadingAt":null,"lastReadingAt":null,"timezone":"UTC"},
          "disclaimer":"Informational summary statistics from stored glucose readings, not a diagnosis or treatment recommendation."
        }
        """.trimIndent()
}
