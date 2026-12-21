package io.healthassistant.android.ui

import io.healthassistant.shared.analytics.CgmAgp
import io.healthassistant.shared.analytics.CgmAgpBin
import io.healthassistant.shared.analytics.CgmAnalytics
import io.healthassistant.shared.analytics.CgmBurden
import io.healthassistant.shared.analytics.CgmBurdenBucket
import io.healthassistant.shared.analytics.CgmGmi
import io.healthassistant.shared.analytics.CgmHyperBurden
import io.healthassistant.shared.analytics.CgmHypoBurden
import io.healthassistant.shared.analytics.CgmMetrics
import io.healthassistant.shared.analytics.CgmQuality
import io.healthassistant.shared.analytics.CgmRangeBand
import io.healthassistant.shared.analytics.CgmSource
import io.healthassistant.shared.analytics.CgmThresholds
import io.healthassistant.shared.analytics.CgmTimeAboveRange
import io.healthassistant.shared.analytics.CgmTimeBelowRange
import io.healthassistant.shared.analytics.CgmTimeInRange
import io.healthassistant.shared.analytics.CgmWindow

internal object CgmTestFixtures {
    fun analytics(
        metrics: CgmMetrics? = metrics(),
        agp: CgmAgp = agp(),
        thresholds: CgmThresholds = thresholds(),
        days: Int = 14,
    ): CgmAnalytics =
        CgmAnalytics(
            schemaVersion = 1,
            patientId = "patient-1",
            window = CgmWindow("2026-12-07T00:00:00Z", "2026-12-21T00:00:00Z", days, "UTC"),
            source =
                CgmSource(
                    biomarkerCodes = listOf("2339-0"),
                    biomarkerSlugs = listOf("blood-glucose"),
                    readings = 4032,
                    skippedReadings = 3,
                    firstReadingAt = "2026-12-07T00:05:00Z",
                    lastReadingAt = "2026-12-20T23:55:00Z",
                ),
            unit = "mg/dL",
            thresholds = thresholds,
            metrics = metrics,
            agp = agp,
            quality =
                CgmQuality(
                    readings = 4032,
                    skippedReadings = 3,
                    daysWithData = 14,
                    daysInWindow = days,
                    coveragePercent = 78.5,
                    firstReadingAt = "2026-12-07T00:05:00Z",
                    lastReadingAt = "2026-12-20T23:55:00Z",
                    timezone = "UTC",
                ),
            disclaimer = "Informational summary statistics from stored glucose readings, not a diagnosis or treatment recommendation.",
        )

    fun thresholds(): CgmThresholds = CgmThresholds(54.0, 70.0, 180.0, 250.0, "mg/dL")

    fun metrics(
        meanGlucose: Double = 142.5,
        standardDeviation: Double? = 41.2,
        coefficientOfVariationPercent: Double? = 28.9,
        gmiPercent: Double = 6.7,
        gmiReliable: Boolean = true,
        gmiDays: Int = 14,
        timeInRangePercent: Double = 68.4,
    ): CgmMetrics =
        CgmMetrics(
            meanGlucose = meanGlucose,
            standardDeviation = standardDeviation,
            coefficientOfVariationPercent = coefficientOfVariationPercent,
            gmi = CgmGmi(gmiPercent, gmiReliable, gmiDays, "3.31 + 0.02392 * mean_mg_dl"),
            timeInRange = CgmTimeInRange(timeInRangePercent, timeInRangePercent * 14.4),
            timeBelowRange =
                CgmTimeBelowRange(
                    veryLow = CgmRangeBand(54.0, 1.2, 17.28),
                    low = CgmRangeBand(70.0, 4.8, 69.12),
                ),
            timeAboveRange =
                CgmTimeAboveRange(
                    high = CgmRangeBand(180.0, 26.8, 385.92),
                    veryHigh = CgmRangeBand(250.0, 5.1, 73.44),
                ),
            burden =
                CgmBurden(
                    hypo =
                        CgmHypoBurden(
                            below54 = CgmBurdenBucket(1.2, 17.28, 2),
                            below70 = CgmBurdenBucket(4.8, 69.12, 5),
                        ),
                    hyper =
                        CgmHyperBurden(
                            above180 = CgmBurdenBucket(26.8, 385.92, 18),
                            above250 = CgmBurdenBucket(5.1, 73.44, 4),
                        ),
                ),
        )

    fun agp(
        available: Boolean = true,
        reason: String? = null,
        minimumDays: Int = 5,
        minimumCoveragePercent: Double = 70.0,
        daysWithData: Int = 14,
        coveragePercent: Double = 78.5,
        bins: List<CgmAgpBin> = bins(),
    ): CgmAgp =
        CgmAgp(
            available = available,
            reason = reason,
            minimumDays = minimumDays,
            minimumCoveragePercent = minimumCoveragePercent,
            daysWithData = daysWithData,
            coveragePercent = coveragePercent,
            bins = bins,
        )

    fun bins(): List<CgmAgpBin> =
        (0 until 48).map { i ->
            val start = i * 30
            val empty = i == 3 || i == 20 || i == 47
            if (empty) {
                CgmAgpBin(start, start + 30, 0, null, null, null, null, null, null)
            } else {
                val p50 = 110.0 + i
                CgmAgpBin(start, start + 30, 40 + i, p50 - 30, p50 - 15, p50, p50 + 15, p50 + 35, p50 + 2)
            }
        }
}
