package io.healthassistant.shared.analytics

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Maximum accepted signed `GET /analytics/cgm` response body. */
const val CGM_ANALYTICS_MAX_BYTES: Int = 256 * 1024

/** Why a CGM analytics fetch produced no usable payload. */
enum class CgmAnalyticsUnavailableReason {
    FEATURE_DISABLED,
    NOT_FOUND,
    VALIDATION,
    NOT_PERMITTED,
    RATE_LIMITED,
    SERVER_UNAVAILABLE,
    TOO_LARGE,
    MALFORMED,
    NETWORK,
}

class CgmAnalyticsException(
    val reason: CgmAnalyticsUnavailableReason,
    message: String,
) : IllegalArgumentException(message)

data class CgmWindow(
    val start: String,
    val end: String,
    val days: Int,
    val timezone: String,
)

data class CgmSource(
    val biomarkerCodes: List<String>,
    val biomarkerSlugs: List<String>,
    val readings: Int,
    val skippedReadings: Int,
    val firstReadingAt: String?,
    val lastReadingAt: String?,
)

data class CgmThresholds(
    val veryLow: Double,
    val low: Double,
    val high: Double,
    val veryHigh: Double,
    val unit: String,
)

data class CgmRangeBand(
    val threshold: Double,
    val percent: Double,
    val minutesPerDay: Double,
)

data class CgmTimeBelowRange(
    val veryLow: CgmRangeBand,
    val low: CgmRangeBand,
)

data class CgmTimeAboveRange(
    val high: CgmRangeBand,
    val veryHigh: CgmRangeBand,
)

data class CgmTimeInRange(
    val percent: Double,
    val minutesPerDay: Double,
)

data class CgmBurdenBucket(
    val percent: Double,
    val minutesPerDay: Double,
    val episodes: Int,
)

data class CgmHypoBurden(
    val below54: CgmBurdenBucket,
    val below70: CgmBurdenBucket,
)

data class CgmHyperBurden(
    val above180: CgmBurdenBucket,
    val above250: CgmBurdenBucket,
)

data class CgmBurden(
    val hypo: CgmHypoBurden,
    val hyper: CgmHyperBurden,
)

data class CgmGmi(
    val percent: Double,
    val reliable: Boolean,
    val days: Int,
    val formula: String,
)

data class CgmMetrics(
    val meanGlucose: Double,
    val standardDeviation: Double?,
    val coefficientOfVariationPercent: Double?,
    val gmi: CgmGmi,
    val timeInRange: CgmTimeInRange,
    val timeBelowRange: CgmTimeBelowRange,
    val timeAboveRange: CgmTimeAboveRange,
    val burden: CgmBurden,
)

data class CgmAgpBin(
    val startMinute: Int,
    val endMinute: Int,
    val count: Int,
    val p10: Double?,
    val p25: Double?,
    val p50: Double?,
    val p75: Double?,
    val p90: Double?,
    val mean: Double?,
)

data class CgmAgp(
    val available: Boolean,
    val reason: String?,
    val minimumDays: Int,
    val minimumCoveragePercent: Double,
    val daysWithData: Int,
    val coveragePercent: Double,
    val bins: List<CgmAgpBin>,
)

data class CgmQuality(
    val readings: Int,
    val skippedReadings: Int,
    val daysWithData: Int,
    val daysInWindow: Int,
    val coveragePercent: Double,
    val firstReadingAt: String?,
    val lastReadingAt: String?,
    val timezone: String,
)

data class CgmAnalytics(
    val schemaVersion: Int,
    val patientId: String?,
    val window: CgmWindow,
    val source: CgmSource,
    val unit: String,
    val thresholds: CgmThresholds,
    val metrics: CgmMetrics?,
    val agp: CgmAgp,
    val quality: CgmQuality,
    val disclaimer: String,
)

/**
 * Defensive parser for the server `CGM analytics` payload (`schemaVersion` 1).
 *
 * Unknown fields are ignored at every object level; row-level problems in the
 * AGP bin list skip only that bin. Document-level problems (including a
 * missing or non-1 `schemaVersion` or a missing required top-level schema
 * field) throw a typed [CgmAnalyticsException] (`TOO_LARGE` before parsing,
 * `MALFORMED` for bad JSON/structure). Nullable standard deviation/CV and null
 * AGP statistics are preserved as `null`.
 */
object CgmAnalyticsParser {
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(source: String): CgmAnalytics {
        if (source.encodeToByteArray().size > CGM_ANALYTICS_MAX_BYTES) {
            fail(CgmAnalyticsUnavailableReason.TOO_LARGE, "analytics response is too large")
        }
        val root =
            try {
                json.parseToJsonElement(source)
            } catch (error: Exception) {
                fail(CgmAnalyticsUnavailableReason.MALFORMED, "analytics response is not valid JSON")
            }
        val document =
            root as? JsonObject
                ?: fail(CgmAnalyticsUnavailableReason.MALFORMED, "analytics response must be an object")
        val schemaVersion =
            document.intValue("schemaVersion")
                ?: fail(CgmAnalyticsUnavailableReason.MALFORMED, "schemaVersion must be an integer")
        if (schemaVersion != 1) fail(CgmAnalyticsUnavailableReason.MALFORMED, "unsupported schemaVersion")
        val unit =
            document.stringValue("unit")?.takeIf { it.isNotBlank() }
                ?: fail(CgmAnalyticsUnavailableReason.MALFORMED, "unit is missing")
        val patientId =
            document.stringValue("patientId")
                ?: fail(CgmAnalyticsUnavailableReason.MALFORMED, "patientId must be a string")
        val windowObject = document.requiredObject("window")
        val window =
            CgmWindow(
                start = windowObject.stringValue("start").orEmpty(),
                end = windowObject.stringValue("end").orEmpty(),
                days = windowObject.intValue("days") ?: 0,
                timezone = windowObject.stringValue("timezone") ?: "UTC",
            )
        val sourceObject = document.requiredObject("source")
        val source =
            CgmSource(
                biomarkerCodes = sourceObject.stringList("biomarkerCodes"),
                biomarkerSlugs = sourceObject.stringList("biomarkerSlugs"),
                readings = sourceObject.intValue("readings") ?: 0,
                skippedReadings = sourceObject.intValue("skippedReadings") ?: 0,
                firstReadingAt = sourceObject.stringValue("firstReadingAt"),
                lastReadingAt = sourceObject.stringValue("lastReadingAt"),
            )
        val thresholdsObject = document.requiredObject("thresholds")
        val thresholds =
            CgmThresholds(
                veryLow = thresholdsObject.requiredNumber("veryLow"),
                low = thresholdsObject.requiredNumber("low"),
                high = thresholdsObject.requiredNumber("high"),
                veryHigh = thresholdsObject.requiredNumber("veryHigh"),
                unit = thresholdsObject.stringValue("unit") ?: unit,
            )
        val metrics =
            when (val element = document["metrics"]) {
                null -> fail(CgmAnalyticsUnavailableReason.MALFORMED, "metrics is missing")
                is JsonNull -> null
                is JsonObject -> parseMetrics(element)
                else -> fail(CgmAnalyticsUnavailableReason.MALFORMED, "metrics must be an object or null")
            }
        val agp = parseAgp(document.requiredObject("agp"))
        val qualityObject = document.requiredObject("quality")
        val quality =
            CgmQuality(
                readings = qualityObject.intValue("readings") ?: source.readings,
                skippedReadings = qualityObject.intValue("skippedReadings") ?: source.skippedReadings,
                daysWithData = qualityObject.intValue("daysWithData") ?: 0,
                daysInWindow = qualityObject.intValue("daysInWindow") ?: window.days,
                coveragePercent = qualityObject.doubleValue("coveragePercent") ?: 0.0,
                firstReadingAt = qualityObject.stringValue("firstReadingAt") ?: source.firstReadingAt,
                lastReadingAt = qualityObject.stringValue("lastReadingAt") ?: source.lastReadingAt,
                timezone = qualityObject.stringValue("timezone") ?: window.timezone,
            )
        val disclaimer =
            document.stringValue("disclaimer")
                ?: fail(CgmAnalyticsUnavailableReason.MALFORMED, "disclaimer must be a string")
        return CgmAnalytics(
            schemaVersion = schemaVersion,
            patientId = patientId,
            window = window,
            source = source,
            unit = unit,
            thresholds = thresholds,
            metrics = metrics,
            agp = agp,
            quality = quality,
            disclaimer = disclaimer,
        )
    }

    private fun parseMetrics(row: JsonObject): CgmMetrics {
        val gmiObject =
            row.objectValue("gmi")
                ?: fail(CgmAnalyticsUnavailableReason.MALFORMED, "metrics.gmi must be an object")
        val tirObject =
            row.objectValue("timeInRange")
                ?: fail(CgmAnalyticsUnavailableReason.MALFORMED, "metrics.timeInRange must be an object")
        val belowObject =
            row.objectValue("timeBelowRange")
                ?: fail(CgmAnalyticsUnavailableReason.MALFORMED, "metrics.timeBelowRange must be an object")
        val aboveObject =
            row.objectValue("timeAboveRange")
                ?: fail(CgmAnalyticsUnavailableReason.MALFORMED, "metrics.timeAboveRange must be an object")
        val burdenObject =
            row.objectValue("burden")
                ?: fail(CgmAnalyticsUnavailableReason.MALFORMED, "metrics.burden must be an object")
        val hypoObject =
            burdenObject.objectValue("hypo")
                ?: fail(CgmAnalyticsUnavailableReason.MALFORMED, "metrics.burden.hypo must be an object")
        val hyperObject =
            burdenObject.objectValue("hyper")
                ?: fail(CgmAnalyticsUnavailableReason.MALFORMED, "metrics.burden.hyper must be an object")
        return CgmMetrics(
            meanGlucose = row.requiredNumber("meanGlucose"),
            standardDeviation = row.doubleValue("standardDeviation"),
            coefficientOfVariationPercent = row.doubleValue("coefficientOfVariationPercent"),
            gmi =
                CgmGmi(
                    percent = gmiObject.requiredNumber("percent"),
                    reliable = gmiObject.boolValue("reliable") ?: false,
                    days = gmiObject.intValue("days") ?: 0,
                    formula = gmiObject.stringValue("formula").orEmpty(),
                ),
            timeInRange =
                CgmTimeInRange(
                    percent = tirObject.requiredNumber("percent"),
                    minutesPerDay = tirObject.doubleValue("minutesPerDay") ?: 0.0,
                ),
            timeBelowRange =
                CgmTimeBelowRange(
                    veryLow = parseRangeBand(belowObject.objectValue("veryLow"), "timeBelowRange.veryLow"),
                    low = parseRangeBand(belowObject.objectValue("low"), "timeBelowRange.low"),
                ),
            timeAboveRange =
                CgmTimeAboveRange(
                    high = parseRangeBand(aboveObject.objectValue("high"), "timeAboveRange.high"),
                    veryHigh = parseRangeBand(aboveObject.objectValue("veryHigh"), "timeAboveRange.veryHigh"),
                ),
            burden =
                CgmBurden(
                    hypo =
                        CgmHypoBurden(
                            below54 = parseBurdenBucket(hypoObject.objectValue("below54"), "burden.hypo.below54"),
                            below70 = parseBurdenBucket(hypoObject.objectValue("below70"), "burden.hypo.below70"),
                        ),
                    hyper =
                        CgmHyperBurden(
                            above180 = parseBurdenBucket(hyperObject.objectValue("above180"), "burden.hyper.above180"),
                            above250 = parseBurdenBucket(hyperObject.objectValue("above250"), "burden.hyper.above250"),
                        ),
                ),
        )
    }

    private fun parseRangeBand(
        row: JsonObject?,
        name: String,
    ): CgmRangeBand {
        val objectRow = row ?: fail(CgmAnalyticsUnavailableReason.MALFORMED, "$name must be an object")
        return CgmRangeBand(
            threshold = objectRow.requiredNumber("threshold"),
            percent = objectRow.requiredNumber("percent"),
            minutesPerDay = objectRow.doubleValue("minutesPerDay") ?: 0.0,
        )
    }

    private fun parseBurdenBucket(
        row: JsonObject?,
        name: String,
    ): CgmBurdenBucket {
        val objectRow = row ?: fail(CgmAnalyticsUnavailableReason.MALFORMED, "$name must be an object")
        return CgmBurdenBucket(
            percent = objectRow.requiredNumber("percent"),
            minutesPerDay = objectRow.doubleValue("minutesPerDay") ?: 0.0,
            episodes = objectRow.intValue("episodes") ?: 0,
        )
    }

    private fun parseAgp(row: JsonObject): CgmAgp {
        val rawBins = row["bins"]
        val bins =
            when (rawBins) {
                null, is JsonNull -> emptyList()
                is JsonArray -> rawBins.mapNotNull(::parseBin)
                else -> fail(CgmAnalyticsUnavailableReason.MALFORMED, "agp.bins must be a list")
            }
        val available = row.boolValue("available") ?: false
        if (available && bins.isEmpty()) {
            fail(CgmAnalyticsUnavailableReason.MALFORMED, "agp.available requires bins")
        }
        return CgmAgp(
            available = available,
            reason = row.stringValue("reason"),
            minimumDays = row.intValue("minimumDays") ?: 5,
            minimumCoveragePercent = row.doubleValue("minimumCoveragePercent") ?: 70.0,
            daysWithData = row.intValue("daysWithData") ?: 0,
            coveragePercent = row.doubleValue("coveragePercent") ?: 0.0,
            bins = bins,
        )
    }

    private fun parseBin(element: JsonElement): CgmAgpBin? {
        val row = element as? JsonObject ?: return null
        val startMinute = row.intValue("startMinute") ?: return null
        val endMinute = row.intValue("endMinute") ?: return null
        return CgmAgpBin(
            startMinute = startMinute,
            endMinute = endMinute,
            count = row.intValue("count") ?: 0,
            p10 = row.doubleValue("p10"),
            p25 = row.doubleValue("p25"),
            p50 = row.doubleValue("p50"),
            p75 = row.doubleValue("p75"),
            p90 = row.doubleValue("p90"),
            mean = row.doubleValue("mean"),
        )
    }

    private fun JsonObject.stringValue(key: String): String? {
        val element = this[key]
        if (element is JsonNull) return null
        val primitive = element as? JsonPrimitive ?: return null
        if (!primitive.isString) return null
        return primitive.content
    }

    private fun JsonObject.objectValue(key: String): JsonObject? =
        when (val element = this[key]) {
            null, is JsonNull -> null
            is JsonObject -> element
            else -> fail(CgmAnalyticsUnavailableReason.MALFORMED, "$key must be an object")
        }

    private fun JsonObject.requiredObject(key: String): JsonObject =
        when (val element = this[key]) {
            is JsonObject -> element
            else -> fail(CgmAnalyticsUnavailableReason.MALFORMED, "$key must be an object")
        }

    private fun JsonObject.boolValue(key: String): Boolean? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        if (primitive.isString) return null
        return when (primitive.content) {
            "true" -> true
            "false" -> false
            else -> null
        }
    }

    private fun JsonObject.intValue(key: String): Int? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        if (primitive is JsonNull || primitive.isString) return null
        return primitive.content.toIntOrNull()
    }

    private fun JsonObject.doubleValue(key: String): Double? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        if (primitive is JsonNull || primitive.isString) return null
        return primitive.content.toDoubleOrNull()?.takeIf { it.isFinite() }
    }

    private fun JsonObject.requiredNumber(key: String): Double =
        doubleValue(key) ?: fail(CgmAnalyticsUnavailableReason.MALFORMED, "$key must be a number")

    private fun JsonObject.stringList(key: String): List<String> {
        val array = this[key] as? JsonArray ?: return emptyList()
        return array.mapNotNull { element ->
            val primitive = element as? JsonPrimitive ?: return@mapNotNull null
            if (!primitive.isString || primitive is JsonNull) null else primitive.content
        }
    }

    private fun fail(
        reason: CgmAnalyticsUnavailableReason,
        message: String,
    ): Nothing = throw CgmAnalyticsException(reason, message)
}
