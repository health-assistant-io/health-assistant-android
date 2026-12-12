package io.healthassistant.android.ui

import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SecureDocumentScreenTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `switching secure destinations keeps the window flag until the last leaves`() {
        var first by mutableStateOf(true)
        var second by mutableStateOf(true)
        composeRule.setContent {
            if (first) SecureDocumentScreen()
            if (second) SecureDocumentScreen()
        }
        assertTrue(secured())

        composeRule.runOnIdle { first = false }
        composeRule.waitForIdle()
        assertTrue(secured())

        composeRule.runOnIdle { second = false }
        composeRule.waitForIdle()
        assertFalse(secured())
    }

    private fun secured(): Boolean = composeRule.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
}
