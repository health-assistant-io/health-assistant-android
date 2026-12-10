package io.healthassistant.android.monitoring

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.healthassistant.shared.sync.OutcomeCount
import io.healthassistant.shared.sync.SyncOutcome
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** W1.5 duplicate surfacing: a `/sync` duplicate counter is a visible warning,
 *  not a silent drop. */
@RunWith(RobolectricTestRunner::class)
class SyncScreenOutcomeTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun screen(
        outcome: SyncOutcome?,
        onOpenDataQuality: (() -> Unit)? = null,
    ) {
        composeRule.setContent {
            SyncScreen(
                monitor = SyncMonitor(lastOutcome = outcome),
                onSyncNow = {},
                onViewFailed = {},
                onOpenDataQuality = onOpenDataQuality,
                onBack = {},
            )
        }
    }

    @Test
    fun `possible duplicates render a plain warning`() {
        screen(SyncOutcome(possibleDuplicates = listOf(OutcomeCount(null, 2))))
        composeRule.onNodeWithTag("sync_outcome_warning").assertIsDisplayed()
        composeRule.onNodeWithText("may duplicate an existing result", substring = true).assertIsDisplayed()
    }

    @Test
    fun `no outcome counters means no warning card`() {
        screen(null)
        composeRule.onNodeWithTag("sync_outcome_warning").assertDoesNotExist()
    }

    @Test
    fun `an unmapped metric is reported as not stored`() {
        screen(SyncOutcome(mappingGaps = listOf(OutcomeCount("ha-power", 3))))
        composeRule.onNodeWithText("were not stored", substring = true).assertIsDisplayed()
    }

    @Test
    fun `the data quality entry opens the screen`() {
        var opened = false
        screen(null, onOpenDataQuality = { opened = true })
        composeRule.onNodeWithText("Data quality").performClick()
        assertTrue(opened)
    }
}
