package io.healthassistant.android.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
        assertTrue("the reading date must be announced", description.contains("2026"))
        assertTrue(description.contains("Double-tap to see the reading"))
    }

    @Test
    fun `a medication row announces its frequency and since date`() {
        composeRule.setContent {
            Screen(
                listOf(
                    SummarySectionView(
                        kind = SummarySectionKind.MEDICATIONS,
                        rows =
                            listOf(
                                SummaryRow(
                                    label = "Metformin",
                                    dose = "500 mg",
                                    frequency = "twice a day",
                                    since = "2026-03-03",
                                    sourceKind = "medication",
                                    sourceId = "m1",
                                    sourceDate = "2026-03-03",
                                    canOpenSheet = true,
                                ),
                            ),
                    ),
                ),
            )
        }

        val description = descriptionOf("Metformin")

        assertTrue(description.contains("twice a day"))
        assertTrue(description.contains("since"))
    }

    @Test
    fun `an allergy row announces its reaction and active status`() {
        composeRule.setContent {
            Screen(
                listOf(
                    SummarySectionView(
                        kind = SummarySectionKind.ALLERGIES,
                        rows =
                            listOf(
                                SummaryRow(
                                    label = "Penicillin",
                                    detail = "rash",
                                    statusWord = "active",
                                    status = SummaryStatus.HIGH,
                                    sourceKind = "allergy",
                                    sourceId = "a1",
                                    canOpenSheet = true,
                                ),
                            ),
                    ),
                ),
            )
        }

        val description = descriptionOf("Penicillin")

        assertTrue(description.contains("rash"))
        assertTrue(description.contains("High"))
        assertTrue(description.contains("active"))
    }

    @Test
    fun `a visit row announces its date and reason`() {
        composeRule.setContent {
            Screen(
                listOf(
                    SummarySectionView(
                        kind = SummarySectionKind.VISITS,
                        rows =
                            listOf(
                                SummaryRow(
                                    label = "Follow-up",
                                    date = "2026-11-03",
                                    detail = "Dr Papadopoulos · Endocrinology",
                                    sourceKind = "examination",
                                    sourceId = "e1",
                                    sourceDate = "2026-11-03",
                                    canOpenSheet = true,
                                    destination = SummaryDestination.Examination("e1"),
                                ),
                            ),
                    ),
                ),
            )
        }

        val description = descriptionOf("Follow-up")

        assertTrue("the visit date must be announced", description.contains("2026"))
        assertTrue(description.contains("Dr Papadopoulos"))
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
    fun `the share actions are disabled with a reason and no dead overflow item`() {
        composeRule.setContent { Screen() }

        composeRule.onNodeWithText("Share as PDF").assertIsNotEnabled()
        composeRule.onNodeWithText("Create a link").assertIsNotEnabled()
        composeRule.onNodeWithText("Sharing arrives with the next update.").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("More").performClick()
        composeRule.onNodeWithText("Shared links").assertDoesNotExist()
    }

    @Test
    fun `the screen has no narrative node`() {
        composeRule.setContent { Screen() }

        composeRule.onNodeWithText("AI summary").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("AI summary", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("Results outside their range").assertIsDisplayed()
    }

    private fun descriptionOf(label: String): String =
        composeRule
            .onNodeWithContentDescription(label, substring = true)
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.ContentDescription)
            ?.joinToString(" ")
            .orEmpty()

    private fun resultsSections(): List<SummarySectionView> =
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
        )

    @androidx.compose.runtime.Composable
    private fun Screen(sections: List<SummarySectionView> = resultsSections()) {
        SummaryScreen(
            state =
                SummaryUiState.Loaded(
                    SummaryView(
                        patientName = "Maria",
                        since = "2026-11-12",
                        madeAt = "2026-12-12T09:14:00Z",
                        sections = sections,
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
