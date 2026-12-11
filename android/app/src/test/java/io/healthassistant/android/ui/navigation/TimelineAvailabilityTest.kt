package io.healthassistant.android.ui.navigation

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import io.healthassistant.shared.data.SurfaceAvailability
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Flag-off gate: a timeline the server reports disabled — or a credential that
 * may not read it — is removed from the bottom bar entirely, not shown as an
 * empty feed. The reason is rendered by the Records hub (`records_timeline_off`).
 */
@RunWith(RobolectricTestRunner::class)
class TimelineAvailabilityTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `a disabled or forbidden timeline is not a tab`() {
        assertFalse(HATab.Timeline in visibleTabs(SurfaceAvailability.DISABLED))
        assertFalse(HATab.Timeline in visibleTabs(SurfaceAvailability.NOT_PERMITTED))
        assertTrue(HATab.Timeline in visibleTabs(SurfaceAvailability.ENABLED))
        assertTrue("unknown keeps the tab while the probe runs", HATab.Timeline in visibleTabs(SurfaceAvailability.UNKNOWN))
        assertTrue("family is never gated by the timeline probe", HATab.Family in visibleTabs(SurfaceAvailability.DISABLED))
        assertTrue("family is never gated by the timeline probe", HATab.Family in visibleTabs(SurfaceAvailability.NOT_PERMITTED))
    }

    @Test
    fun `the bar hides the timeline tab when the server turned it off`() {
        composeRule.setContent {
            Column {
                HABottomBar(
                    currentRoute = HATab.Home.route,
                    onTabSelected = {},
                    tabs = visibleTabs(SurfaceAvailability.DISABLED),
                )
            }
        }

        composeRule.onNodeWithText("Home").assertIsDisplayed()
        composeRule.onNodeWithText("Records").assertIsDisplayed()
        composeRule.onNodeWithText("Profile").assertIsDisplayed()
        composeRule.onNodeWithText("Timeline").assertDoesNotExist()
    }

    @Test
    fun `the bar keeps the timeline tab when the probe has not answered`() {
        composeRule.setContent {
            Column {
                HABottomBar(
                    currentRoute = HATab.Home.route,
                    onTabSelected = {},
                    tabs = visibleTabs(SurfaceAvailability.UNKNOWN),
                )
            }
        }

        composeRule.onNodeWithText("Timeline").assertIsDisplayed()
    }
}
