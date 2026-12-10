package io.healthassistant.android.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import io.healthassistant.shared.data.ObservationPoint
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** W1.5 CGM gate: the view plots the stored readings and says TIR needs server
 *  analytics; the only transformation keeps one point per reading. */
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
    fun `loaded view shows the curve and the server-analytics label`() {
        composeRule.setContent {
            GlucoseScreen(
                title = "Blood Glucose",
                unit = "mmol/L",
                state =
                    GlucoseUiState.Loaded(
                        dayStartMs = 1_000_000_000_000,
                        points = listOf(point("a", "2026-12-10T08:00:00Z", 5.2)),
                        latest = point("a", "2026-12-10T08:00:00Z", 5.2),
                    ),
                onRetry = {},
                onBack = {},
            )
        }
        composeRule.onNodeWithTag("glucose_chart").assertIsDisplayed()
        composeRule.onNodeWithTag("cgm_tir_notice").assertIsDisplayed()
        composeRule.onNodeWithText("Time in range needs server analytics").assertIsDisplayed()
        assertEquals(
            "the CGM view must not render a percentage-in-range value",
            0,
            composeRule.onAllNodesWithText("%", substring = true).fetchSemanticsNodes().size,
        )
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
    }
}
