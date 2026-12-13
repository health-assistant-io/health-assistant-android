package io.healthassistant.android.ui.navigation

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** R1 gate: the bottom navigation bar renders all top-level destinations and
 *  routes tab taps to [onTabSelected]. Uses `setContent` so it stays
 *  independent of AppRoot's onboarding/credential state. */
@RunWith(RobolectricTestRunner::class)
class HABottomBarTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun shows_all_four_tabs() {
        composeRule.setContent {
            Column {
                HABottomBar(currentRoute = HATab.Home.route, onTabSelected = {})
            }
        }

        composeRule.onNodeWithText("Home").assertIsDisplayed()
        composeRule.onNodeWithText("Records").assertIsDisplayed()
        composeRule.onNodeWithText("Timeline").assertIsDisplayed()
        composeRule.onNodeWithText("Family").assertIsDisplayed()
        composeRule.onNodeWithText("Profile").assertIsDisplayed()
    }

    @Test
    fun tapping_a_tab_reports_the_selection() {
        var picked: HATab? = null
        composeRule.setContent {
            Column {
                HABottomBar(currentRoute = HATab.Home.route, onTabSelected = { picked = it })
            }
        }

        composeRule.onNodeWithText("Records").performClick()

        assertEquals(HATab.Records, picked)
    }

    /** The reported 200% capture: five labels split inside the word
     *  ("Recor / ds", "Timeli / ne"). At a large font scale the labels are
     *  dropped instead; the icon keeps the label as its content description,
     *  so the tab is still named and operable — never clipped or split. */
    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    fun every_label_is_whole_or_absent_but_described_at_200_percent() {
        var picked: HATab? = null
        setBarAtFontScale(2.0f) { picked = it }

        HATab.entries.forEach { tab ->
            val label = tab.name
            val textNodes = composeRule.onAllNodesWithText(label).fetchSemanticsNodes()
            if (textNodes.isEmpty()) {
                composeRule
                    .onNodeWithContentDescription(label)
                    .assertIsDisplayed()
                    .assertHasClickAction()
            } else {
                assertEquals("a shown label must stay whole", label, barLabelLines(label).joinToString(" "))
            }
        }

        composeRule.onNodeWithContentDescription("Records").performClick()
        assertEquals(HATab.Records, picked)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    fun label_line_structure_at_normal_scale_is_unchanged() {
        setBarAtFontScale(1.0f)
        assertEveryLabelIsOneWholeLine()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    fun label_line_structure_at_130_percent_is_unchanged() {
        setBarAtFontScale(1.3f)
        assertEveryLabelIsOneWholeLine()
    }

    private fun setBarAtFontScale(
        fontScale: Float,
        onTabSelected: (HATab) -> Unit = {},
    ) {
        composeRule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density = base.density, fontScale = fontScale)) {
                Column {
                    HABottomBar(currentRoute = HATab.Home.route, onTabSelected = onTabSelected)
                }
            }
        }
    }

    private fun assertEveryLabelIsOneWholeLine() {
        HATab.entries.forEach { tab ->
            assertEquals(listOf(tab.name), barLabelLines(tab.name))
        }
    }

    /** Reconstructs the rendered label lines so a mid-word split ("Recor" +
     *  "ds") can never rejoin to the label. */
    private fun barLabelLines(label: String): List<String> {
        val layouts = mutableListOf<TextLayoutResult>()
        composeRule
            .onNodeWithText(label, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        val text = layout.layoutInput.text.text
        return (0 until layout.lineCount).map { line ->
            text.substring(layout.getLineStart(line), layout.getLineEnd(line)).trim()
        }
    }
}
