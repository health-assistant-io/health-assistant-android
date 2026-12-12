package io.healthassistant.android.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import io.healthassistant.shared.data.SummaryDestination
import io.healthassistant.shared.data.SummaryRangeText
import io.healthassistant.shared.data.SummaryRow
import io.healthassistant.shared.data.SummarySectionKind
import io.healthassistant.shared.data.SummarySectionView
import io.healthassistant.shared.data.SummaryStatus
import io.healthassistant.shared.data.SummaryUiState
import io.healthassistant.shared.data.SummaryView
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
class SummaryA11ySemanticsTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `section titles and the screen title are headings`() {
        composeRule.setContent { Screen() }

        val title = composeRule.onNodeWithText("Visit summary").fetchSemanticsNode()
        assertTrue(title.config.getOrNull(SemanticsProperties.Heading) != null)

        val section = composeRule.onNodeWithText("Results outside their range").fetchSemanticsNode()
        assertTrue(section.config.getOrNull(SemanticsProperties.Heading) != null)
    }

    @Test
    fun `a numeric row is one node that reads the range with to, not an en dash`() {
        composeRule.setContent { Screen() }

        val row =
            composeRule
                .onNodeWithContentDescription("Potassium", substring = true)
                .fetchSemanticsNode()
        val description =
            row.config
                .getOrNull(SemanticsProperties.ContentDescription)
                ?.joinToString(" ")
                .orEmpty()

        assertTrue(description.contains("5.6 mmol/L"))
        assertTrue(description.contains("High"))
        assertTrue(description.contains("Outside 3.5 to 5.1"))
        assertFalse("TalkBack must not read an en dash", description.contains("3.5–5.1"))
        assertTrue(description.contains("Double-tap to see the reading"))
    }

    @Test
    fun `the status chip is inside the row, not a separate stop`() {
        composeRule.setContent { Screen() }

        composeRule.onNodeWithText("High").assertDoesNotExist()
    }

    @Test
    fun `the anchor chip is one button node`() {
        composeRule.setContent { Screen() }

        val anchor =
            composeRule
                .onNodeWithContentDescription("Changes since", substring = true)
                .fetchSemanticsNode()
        val description =
            anchor.config
                .getOrNull(SemanticsProperties.ContentDescription)
                ?.joinToString(" ")
                .orEmpty()

        assertTrue(description.contains("button"))
        assertTrue(description.contains("Change the starting date"))
    }

    @Test
    fun `every row clears 48 dp of touch height`() {
        composeRule.setContent { Screen() }

        val row = composeRule.onNodeWithContentDescription("Potassium", substring = true).fetchSemanticsNode()
        val minPx = 48f * composeRule.density.density
        assertTrue(
            "row height ${row.boundsInRoot.height} < $minPx",
            row.boundsInRoot.height.roundToInt() >= minPx.roundToInt(),
        )
    }

    @Test
    fun `the screen has no narrative node`() {
        composeRule.setContent { Screen() }

        composeRule.onNodeWithText("AI summary").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("AI summary", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("Results outside their range").assertIsDisplayed()
    }

    @androidx.compose.runtime.Composable
    private fun Screen() {
        SummaryScreen(
            state =
                SummaryUiState.Loaded(
                    SummaryView(
                        patientName = "Maria",
                        since = "2026-11-12",
                        madeAt = "2026-12-12T09:14:00Z",
                        sections =
                            listOf(
                                SummarySectionView(
                                    kind = SummarySectionKind.RESULTS,
                                    rows =
                                        listOf(
                                            SummaryRow(
                                                label = "Potassium",
                                                value = "5.6",
                                                unit = "mmol/L",
                                                status = SummaryStatus.HIGH,
                                                range = SummaryRangeText("3.5", "5.1"),
                                                date = "2026-11-03",
                                                sourceKind = "observation",
                                                sourceId = "potassium",
                                                sourceDate = "2026-11-03",
                                                numeric = true,
                                                canOpenSheet = true,
                                                destination = SummaryDestination.Biomarker("potassium"),
                                            ),
                                        ),
                                ),
                            ),
                    ),
                ),
            onBack = {},
            onRefresh = {},
            onPickAnchor = {},
            onOpenSync = {},
            onOpenBiomarker = {},
            onOpenExam = {},
        )
    }
}
