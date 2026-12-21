package io.healthassistant.android.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.healthassistant.shared.data.ObservationPoint
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** CGM gate: the view plots stored readings and renders server-computed
 *  analytics; it never computes clinical metrics on device. */
@RunWith(RobolectricTestRunner::class)
class GlucoseScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun point(
        id: String,
        at: String,
        value: Double,
    ) = ObservationPoint(
        id = id,
        effectiveDatetime = at,
        rawValue = value,
        normalizedUnit = "mmol/L",
    )

    private fun loaded() =
        GlucoseUiState.Loaded(
            dayStartMs = 1_000_000_000_000,
            points = listOf(point("a", "2026-12-10T08:00:00Z", 5.2)),
            latest = point("a", "2026-12-10T08:00:00Z", 5.2),
        )

    private fun setLoaded(
        analytics: CgmAnalyticsUiState = CgmAnalyticsUiState.Loaded(CgmTestFixtures.analytics()),
        periodDays: Int = 14,
        onSelectPeriod: (Int) -> Unit = {},
        onRetryAnalytics: () -> Unit = {},
        onRetry: () -> Unit = {},
    ) {
        composeRule.setContent {
            GlucoseScreen(
                title = "Blood Glucose",
                unit = "mmol/L",
                state = loaded(),
                analytics = analytics,
                periodDays = periodDays,
                onSelectPeriod = onSelectPeriod,
                onRetryAnalytics = onRetryAnalytics,
                onRetry = onRetry,
                onBack = {},
            )
        }
    }

    @Test
    fun `the curve is the raw readings and nothing is aggregated client-side`() {
        val points =
            listOf(
                point("a", "2026-12-10T08:00:00Z", 5.2),
                point("b", "2026-12-10T12:00:00Z", 7.4),
                point("c", "2026-12-10T20:00:00Z", 6.1),
            )
        val curve = glucoseCurve(points)
        assertEquals(3, curve.size)
        assertEquals(listOf(5.2f, 7.4f, 6.1f), curve.map { it.value })
    }

    @Test
    fun `loaded view shows the curve and the server analytics card instead of the old notice`() {
        setLoaded()
        composeRule.onNodeWithTag("glucose_chart").assertIsDisplayed()
        composeRule.onNodeWithTag("cgm_analytics_card").assertIsDisplayed()
        composeRule.onNodeWithTag("cgm_tir_notice").assertDoesNotExist()
        composeRule.onNodeWithText("Time in range needs server analytics").assertDoesNotExist()
        composeRule.onNodeWithText("CGM analytics").assertIsDisplayed()
        composeRule.onNodeWithText("Time in range").assertExists()
        composeRule.onNodeWithText("68.4%").assertExists()
        composeRule.onNodeWithText("Mean glucose").assertExists()
        composeRule.onNodeWithText("142.5 mg/dL").assertExists()
        composeRule.onNodeWithText("Variability 28.9% · SD 41.2 mg/dL").assertExists()
        composeRule.onNodeWithText("GMI (glucose management indicator)").assertExists()
        composeRule.onNodeWithText("Reliable — based on 14 days of data").assertExists()
        composeRule.onNodeWithText("GMI is an estimate from sensor glucose, not a lab HbA1c.").assertExists()
        composeRule.onNodeWithText("Below 70 mg/dL").assertExists()
        composeRule.onNodeWithText("Below 54 mg/dL (very low)").assertExists()
        composeRule.onNodeWithText("Above 180 mg/dL").assertExists()
        composeRule.onNodeWithText("Above 250 mg/dL (very high)").assertExists()
        composeRule
            .onNodeWithText("Very low <54 · Low <70 · High >180 · Very high >250 mg/dL")
            .assertExists()
        composeRule.onNodeWithText("Low episodes under 70 mg/dL: 5").assertExists()
        composeRule.onNodeWithText("High episodes over 180 mg/dL: 18").assertExists()
        composeRule.onNodeWithText("14 of 14 days with data · 78.5% coverage").assertExists()
        composeRule
            .onNodeWithText(
                "Informational summary statistics from stored glucose readings, not a diagnosis or treatment recommendation.",
            ).assertExists()
    }

    @Test
    fun `null sd and cv render a dash`() {
        setLoaded(
            analytics =
                CgmAnalyticsUiState.Loaded(
                    CgmTestFixtures.analytics(
                        metrics =
                            CgmTestFixtures.metrics(
                                standardDeviation = null,
                                coefficientOfVariationPercent = null,
                            ),
                    ),
                ),
        )
        composeRule.onNodeWithText("Variability — · SD —").assertExists()
    }

    @Test
    fun `unreliable gmi shows the unreliable note and caveat`() {
        setLoaded(
            analytics =
                CgmAnalyticsUiState.Loaded(
                    CgmTestFixtures.analytics(
                        metrics =
                            CgmTestFixtures.metrics(
                                gmiReliable = false,
                                gmiDays = 5,
                            ),
                    ),
                ),
        )
        composeRule.onNodeWithText("Unreliable — based on 5 days of data (under 14)").assertExists()
        composeRule.onNodeWithText("GMI is an estimate from sensor glucose, not a lab HbA1c.").assertExists()
    }

    @Test
    fun `agp chart carries an accessible description summarising period and tir`() {
        setLoaded()
        composeRule
            .onNodeWithTag("cgm_agp_chart")
            .assertExists()
        composeRule
            .onNodeWithContentDescription(
                "24-hour glucose profile over 14 days. The bands show the 10th–90th and 25th–75th percentiles with a median line. Time in range 68.4%.",
            ).assertExists()
    }

    @Test
    fun `insufficient agp explains minimums and actual days and coverage`() {
        setLoaded(
            analytics =
                CgmAnalyticsUiState.Loaded(
                    CgmTestFixtures.analytics(
                        agp =
                            CgmTestFixtures.agp(
                                available = false,
                                reason = "insufficient_days",
                                minimumDays = 5,
                                minimumCoveragePercent = 70.0,
                                daysWithData = 2,
                                coveragePercent = 40.5,
                                bins = emptyList(),
                            ),
                    ),
                ),
        )
        composeRule.onNodeWithTag("cgm_agp_chart").assertDoesNotExist()
        composeRule.onNodeWithText("Not enough days with data for the 24-hour profile").assertExists()
        composeRule
            .onNodeWithText(
                "Needs at least 5 days with data and 70.0% coverage. This period has 2 days with data and 40.5% coverage.",
            ).assertExists()
    }

    @Test
    fun `insufficient coverage and no data reasons are reason aware`() {
        setLoaded(
            analytics =
                CgmAnalyticsUiState.Loaded(
                    CgmTestFixtures.analytics(
                        agp =
                            CgmTestFixtures.agp(
                                available = false,
                                reason = "insufficient_coverage",
                                daysWithData = 6,
                                coveragePercent = 21.0,
                                bins = emptyList(),
                            ),
                    ),
                ),
        )
        composeRule.onNodeWithText("Not enough coverage for the 24-hour profile").assertExists()
    }

    @Test
    fun `no-data analytics response shows the empty state`() {
        setLoaded(
            analytics =
                CgmAnalyticsUiState.Loaded(
                    CgmTestFixtures.analytics(
                        metrics = null,
                        agp =
                            CgmTestFixtures.agp(
                                available = false,
                                reason = "no_data",
                                daysWithData = 0,
                                coveragePercent = 0.0,
                                bins = emptyList(),
                            ),
                    ),
                ),
        )
        composeRule.onNodeWithTag("cgm_analytics_no_data").assertIsDisplayed()
        composeRule.onNodeWithText("No glucose readings in this period.").assertExists()
    }

    @Test
    fun `loading analytics shows the compact loading state`() {
        setLoaded(analytics = CgmAnalyticsUiState.Loading)
        composeRule.onNodeWithTag("cgm_analytics_card").assertIsDisplayed()
        composeRule.onNodeWithTag("cgm_analytics_loading").assertIsDisplayed()
        composeRule.onNodeWithText("Loading CGM analytics…").assertExists()
        composeRule.onNodeWithTag("glucose_chart").assertIsDisplayed()
    }

    @Test
    fun `analytics error shows a safe message and retries`() {
        var retried = false
        setLoaded(
            analytics = CgmAnalyticsUiState.Error("Couldn't load CGM analytics."),
            onRetryAnalytics = { retried = true },
        )
        composeRule.onNodeWithText("Couldn't load CGM analytics.").assertExists()
        composeRule.onNodeWithTag("cgm_analytics_retry").performClick()
        assertEquals(true, retried)
        composeRule.onNodeWithTag("glucose_chart").assertIsDisplayed()
    }

    @Test
    fun `unavailable analytics shows no notice and keeps the raw curve`() {
        setLoaded(analytics = CgmAnalyticsUiState.Unavailable)
        composeRule.onNodeWithTag("glucose_chart").assertIsDisplayed()
        composeRule.onNodeWithTag("cgm_analytics_card").assertDoesNotExist()
        composeRule.onNodeWithTag("cgm_tir_notice").assertDoesNotExist()
        composeRule.onNodeWithText("Time in range needs server analytics").assertDoesNotExist()
    }

    @Test
    fun `period selector marks the current period and fires the selection`() {
        var selected = 0
        setLoaded(periodDays = 14, onSelectPeriod = { selected = it })
        composeRule.onNodeWithTag("cgm_period_14").assertIsSelected()
        composeRule.onNodeWithTag("cgm_period_30").performClick()
        assertEquals(30, selected)
        composeRule.onNodeWithText("Analytics period", substring = false).assertDoesNotExist()
        composeRule.onNodeWithText("Period").assertExists()
    }

    @Test
    fun `analytics renders in empty day state when loaded from server`() {
        composeRule.setContent {
            GlucoseScreen(
                title = "Blood Glucose",
                unit = "mmol/L",
                state = GlucoseUiState.Empty(latestReading = false),
                analytics = CgmAnalyticsUiState.Loaded(CgmTestFixtures.analytics()),
                onRetry = {},
                onBack = {},
            )
        }
        composeRule.onNodeWithText("No glucose readings yet.").assertIsDisplayed()
        composeRule.onNodeWithTag("cgm_analytics_card").assertIsDisplayed()
        composeRule.onNodeWithText("Time in range").assertExists()
        assertEquals(
            "empty day with unavailable analytics still renders no percentages",
            0,
            composeRule.onAllNodesWithText("Time in range needs server analytics").fetchSemanticsNodes().size,
        )
    }

    @Test
    fun `analytics renders below a raw error state when loaded`() {
        composeRule.setContent {
            GlucoseScreen(
                title = "Blood Glucose",
                unit = "mmol/L",
                state = GlucoseUiState.Error("Couldn't load readings."),
                analytics = CgmAnalyticsUiState.Loaded(CgmTestFixtures.analytics()),
                onRetry = {},
                onBack = {},
            )
        }
        composeRule.onNodeWithText("Couldn't load readings.").assertExists()
        composeRule.onNodeWithTag("cgm_analytics_card").assertIsDisplayed()
    }

    @Test
    fun `unit labels come from the analytics payload`() {
        val base = CgmTestFixtures.analytics()
        setLoaded(
            analytics =
                CgmAnalyticsUiState.Loaded(
                    base.copy(
                        unit = "mmol/L",
                        thresholds = base.thresholds.copy(unit = "mmol/L"),
                    ),
                ),
        )
        composeRule.onNodeWithText("142.5 mmol/L").assertExists()
        composeRule.onNodeWithText("Very low <54 · Low <70 · High >180 · Very high >250 mmol/L").assertExists()
        composeRule.onNodeWithText("Low episodes under 70 mmol/L: 5").assertExists()
    }

    @Test
    fun `agp hour axis labels use the localized format`() {
        setLoaded()
        composeRule.onNodeWithText("0h").assertExists()
        composeRule.onNodeWithText("24h").assertExists()
    }

    @Test
    fun `empty view says there are no readings without estimating a range`() {
        composeRule.setContent {
            GlucoseScreen(
                title = "Blood Glucose",
                unit = "mmol/L",
                state = GlucoseUiState.Empty(latestReading = false),
                onRetry = {},
                onBack = {},
            )
        }
        composeRule.onNodeWithText("No glucose readings yet.").assertIsDisplayed()
        composeRule.onNodeWithText("Time in range needs server analytics").assertDoesNotExist()
        composeRule.onNodeWithTag("cgm_analytics_card").assertDoesNotExist()
        assertEquals(
            "empty raw day must not render analytics percentages",
            0,
            composeRule.onAllNodesWithText("%", substring = true).fetchSemanticsNodes().size,
        )
    }
}
