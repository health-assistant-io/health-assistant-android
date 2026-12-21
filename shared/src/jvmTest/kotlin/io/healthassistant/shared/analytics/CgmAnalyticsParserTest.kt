package io.healthassistant.shared.analytics

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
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
        assertEquals("1a2b3c4d-5e6f-4071-8293-a4b5c6d7e8f9", analytics.patientId)
        assertEquals("2026-12-01T00:00:00Z", analytics.window.start)
        assertEquals("2026-12-15T00:00:00Z", analytics.window.end)
        assertEquals(14, analytics.window.days)
        assertEquals("UTC", analytics.window.timezone)
        assertEquals(listOf("2339-0"), analytics.source.biomarkerCodes)
        assertEquals(listOf("glucose"), analytics.source.biomarkerSlugs)
        assertEquals(3696, analytics.source.readings)
        assertEquals(4, analytics.source.skippedReadings)
        assertEquals("2026-12-01T00:00:00Z", analytics.source.firstReadingAt)
        assertEquals("2026-12-14T23:55:00Z", analytics.source.lastReadingAt)
        assertEquals("mg/dL", analytics.unit)
        assertEquals(54.0, analytics.thresholds.veryLow, 0.0)
        assertEquals(70.0, analytics.thresholds.low, 0.0)
        assertEquals(180.0, analytics.thresholds.high, 0.0)
        assertEquals(250.0, analytics.thresholds.veryHigh, 0.0)
        assertEquals("mg/dL", analytics.thresholds.unit)
        val metrics = analytics.metrics!!
        assertEquals(138.4, metrics.meanGlucose, 0.0)
        assertEquals(42.7, metrics.standardDeviation!!, 0.0)
        assertEquals(30.9, metrics.coefficientOfVariationPercent!!, 0.0)
        assertEquals(6.62, metrics.gmi.percent, 0.0)
        assertTrue(metrics.gmi.reliable)
        assertEquals(14, metrics.gmi.days)
        assertEquals(72.5, metrics.timeInRange.percent, 0.0)
        assertEquals(1044.0, metrics.timeInRange.minutesPerDay, 0.0)
        assertEquals(54.0, metrics.timeBelowRange.veryLow.threshold, 0.0)
        assertEquals(1.2, metrics.timeBelowRange.veryLow.percent, 0.0)
        assertEquals(70.0, metrics.timeBelowRange.low.threshold, 0.0)
        assertEquals(5.4, metrics.timeBelowRange.low.percent, 0.0)
        assertEquals(180.0, metrics.timeAboveRange.high.threshold, 0.0)
        assertEquals(22.1, metrics.timeAboveRange.high.percent, 0.0)
        assertEquals(250.0, metrics.timeAboveRange.veryHigh.threshold, 0.0)
        assertEquals(4.8, metrics.timeAboveRange.veryHigh.percent, 0.0)
        assertEquals(3, metrics.burden.hypo.below54.episodes)
        assertEquals(9, metrics.burden.hypo.below70.episodes)
        assertEquals(11, metrics.burden.hyper.above180.episodes)
        assertEquals(4, metrics.burden.hyper.above250.episodes)
        assertTrue(analytics.agp.available)
        assertNull(analytics.agp.reason)
        assertEquals(5, analytics.agp.minimumDays)
        assertEquals(70.0, analytics.agp.minimumCoveragePercent, 0.0)
        assertEquals(14, analytics.agp.daysWithData)
        assertEquals(91.7, analytics.agp.coveragePercent, 0.0)
        assertEquals(48, analytics.agp.bins.size)
        assertEquals(0, analytics.agp.bins.first().startMinute)
        assertEquals(1440, analytics.agp.bins.last().endMinute)
        assertNull(analytics.agp.bins[8].p50)
        assertNull(analytics.agp.bins[8].p10)
        assertNull(analytics.agp.bins[8].mean)
        assertEquals(0, analytics.agp.bins[8].count)
        assertEquals(112.0, analytics.agp.bins.first().p50!!, 0.0)
        assertEquals(3696, analytics.quality.readings)
        assertEquals(4, analytics.quality.skippedReadings)
        assertEquals(14, analytics.quality.daysWithData)
        assertEquals(14, analytics.quality.daysInWindow)
        assertEquals(91.7, analytics.quality.coveragePercent, 0.0)
        assertEquals("UTC", analytics.quality.timezone)
        assertEquals(
            "Informational summary statistics from stored glucose readings, not a diagnosis or treatment recommendation.",
            analytics.disclaimer,
        )
    }

    @Test
    fun `golden fixture parses into the generated CGMResponse model`() {
        val parsed: io.healthassistant.bridge.models.CGMResponse = CgmAnalyticsParser.parse(fixture())
        assertEquals(1, parsed.schemaVersion)
        assertEquals("1a2b3c4d-5e6f-4071-8293-a4b5c6d7e8f9", parsed.patientId)
        assertEquals(48, parsed.agp.bins.size)
        assertEquals(3696, parsed.quality.readings)
    }

    @Test
    fun `unknown fields are tolerated at every object level`() {
        val extended =
            fixture()
                .replaceFirst("\"schemaVersion\": 1,", "\"schemaVersion\": 1,\n  \"futureTop\": {\"x\": [1, 2]},")
                .replaceFirst("\"biomarkerCodes\": [", "\"futureSource\": true,\n    \"biomarkerCodes\": [")
                .replaceFirst("\"unit\": \"mg/dL\",", "\"unit\": \"mg/dL\",\n    \"futureThreshold\": true,")
                .replaceFirst("\"meanGlucose\": 138.4,", "\"meanGlucose\": 138.4,\n    \"futureMetric\": \"x\",")
                .replaceFirst("\"timeInRange\": {", "\"timeInRange\": {\n      \"futureTir\": 1,")
                .replaceFirst("\"days\": 14,", "\"days\": 14,\n      \"futureGmi\": 1,")
                .replaceFirst("\"episodes\": 3", "\"episodes\": 3,\n        \"futureBurden\": null")
                .replaceFirst("\"available\": true,", "\"available\": true,\n    \"futureAgp\": [],")
                .replaceFirst("\"count\": 84,", "\"count\": 84,\n        \"futureBin\": {},")
                .replaceFirst("\"daysInWindow\": 14,", "\"daysInWindow\": 14,\n    \"futureQuality\": 0,")
        val analytics = CgmAnalyticsParser.parse(extended)
        assertEquals(138.4, analytics.metrics!!.meanGlucose, 0.0)
        assertEquals(48, analytics.agp.bins.size)
        assertEquals(3696, analytics.quality.readings)
        assertEquals(3696, analytics.source.readings)
    }

    @Test
    fun `bundled fixture stays within the bounded response cap`() {
        val source = fixture()
        val bytes = source.encodeToByteArray()
        assertTrue(bytes.isNotEmpty())
        assertTrue(bytes.size <= CGM_ANALYTICS_MAX_BYTES)
        val analytics = CgmAnalyticsParser.parse(source)
        assertEquals("1a2b3c4d-5e6f-4071-8293-a4b5c6d7e8f9", analytics.patientId)
        assertEquals(48, analytics.agp.bins.size)
    }

    @Test
    fun `null standard deviation and cv stay null`() {
        val analytics =
            CgmAnalyticsParser.parse(
                fixture()
                    .replace("\"standardDeviation\": 42.7", "\"standardDeviation\": null")
                    .replace("\"coefficientOfVariationPercent\": 30.9", "\"coefficientOfVariationPercent\": null"),
            )
        val metrics = analytics.metrics!!
        assertNull(metrics.standardDeviation)
        assertNull(metrics.coefficientOfVariationPercent)
        assertEquals(138.4, metrics.meanGlucose, 0.0)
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
                        "\"bins\": [\n      {\"startMinute\": \"bad\"},\n      {\"startMinute\": 0},\n      \"junk\",\n      [1, 2],",
                    ),
            )
        assertEquals(48, analytics.agp.bins.size)
        assertEquals(0, analytics.agp.bins.first().startMinute)
        assertEquals(30, analytics.agp.bins.first().endMinute)
        assertEquals(112.0, analytics.agp.bins.first().p50!!, 0.0)
        assertEquals(1440, analytics.agp.bins.last().endMinute)
    }

    @Test
    fun `oversized response is rejected as too large before parsing`() {
        val error =
            runCatching { CgmAnalyticsParser.parse(" ".repeat(CGM_ANALYTICS_MAX_BYTES + 1)) }
                .exceptionOrNull() as CgmAnalyticsException
        assertEquals(CgmAnalyticsUnavailableReason.TOO_LARGE, error.reason)
    }

    @Test
    fun `missing required top-level fields are typed malformed`() {
        listOf(
            "schemaVersion",
            "patientId",
            "window",
            "source",
            "unit",
            "thresholds",
            "metrics",
            "agp",
            "quality",
            "disclaimer",
        ).forEach { field ->
            assertMalformed(withoutTopLevelField(field))
        }
    }

    @Test
    fun `unsupported or missing schema version is typed malformed`() {
        listOf(
            withoutTopLevelField("schemaVersion"),
            minimalJson().replace("\"schemaVersion\":1", "\"schemaVersion\":2"),
            minimalJson().replace("\"schemaVersion\":1", "\"schemaVersion\":0"),
            minimalJson().replace("\"schemaVersion\":1", "\"schemaVersion\":null"),
            minimalJson().replace("\"schemaVersion\":1", "\"schemaVersion\":1.5"),
            minimalJson().replace("\"schemaVersion\":1", "\"schemaVersion\":\"1\""),
        ).forEach { source ->
            assertMalformed(source)
        }
    }

    @Test
    fun `agp available requires at least one valid bin`() {
        listOf(
            """{"available":true,"bins":[]}""",
            """{"available":true}""",
            """{"available":true,"bins":["junk",{"startMinute":"bad"},{}]}""",
        ).forEach { agp ->
            assertMalformed(minimalJson(agp = agp))
        }
        val unavailable =
            CgmAnalyticsParser.parse(
                minimalJson(
                    agp =
                        """{"available":false,"reason":"no_data","minimumDays":5,
                        "minimumCoveragePercent":70,"daysWithData":0,"coveragePercent":0.0,"bins":[]}""",
                ),
            )
        assertFalse(unavailable.agp.available)
        assertEquals("no_data", unavailable.agp.reason)
        assertTrue(unavailable.agp.bins.isEmpty())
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
        ).forEach(::assertMalformed)
    }

    private fun assertMalformed(source: String) {
        val error =
            runCatching { CgmAnalyticsParser.parse(source) }
                .exceptionOrNull() as CgmAnalyticsException
        assertEquals(source.take(80), CgmAnalyticsUnavailableReason.MALFORMED, error.reason)
    }

    private fun withoutTopLevelField(field: String): String {
        val document = Json.parseToJsonElement(minimalJson()).jsonObject
        return JsonObject(document.filterKeys { it != field }).toString()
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
