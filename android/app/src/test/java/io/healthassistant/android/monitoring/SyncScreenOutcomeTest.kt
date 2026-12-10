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
        onDismissOutcome: (() -> Unit)? = null,
    ) {
        composeRule.setContent {
            SyncScreen(
                monitor = SyncMonitor(lastOutcome = outcome),
                onSyncNow = {},
                onViewFailed = {},
                onOpenDataQuality = onOpenDataQuality,
                onDismissOutcome = onDismissOutcome,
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
    fun `an unmapped metric is reported as not recognised`() {
        screen(SyncOutcome(mappingGaps = listOf(OutcomeCount("ha-power", 3))))
        composeRule.onNodeWithText("doesn't recognise the metric", substring = true).assertIsDisplayed()
    }

    @Test
    fun `a validation rejection is reported separately`() {
        screen(SyncOutcome(rejected = listOf(OutcomeCount("8867-4", 2))))
        composeRule.onNodeWithText("rejected them during validation", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("doesn't recognise", substring = true).assertDoesNotExist()
    }

    @Test
    fun `the warning can be acknowledged`() {
        var dismissed = false
        screen(SyncOutcome(possibleDuplicates = listOf(OutcomeCount(null, 1))), onDismissOutcome = { dismissed = true })
        composeRule.onNodeWithText("Dismiss").performClick()
        assertTrue(dismissed)
    }

    @Test
    fun `the data quality entry opens the screen`() {
        var opened = false
        screen(null, onOpenDataQuality = { opened = true })
        composeRule.onNodeWithText("Data quality").performClick()
        assertTrue(opened)
    }
}
