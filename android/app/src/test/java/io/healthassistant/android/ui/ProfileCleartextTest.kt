package io.healthassistant.android.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ProfileCleartextTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun screen(
        cleartextConnection: Boolean,
        cleartextAllowed: Boolean = true,
        onRequireHttps: () -> Unit = {},
    ) {
        composeRule.setContent {
            ProfileScreen(
                connectionLabel = "http://192.168.1.10:8000",
                connectionId = "11111111-2222-3333-4444-555555555555",
                onSwitchConnection = null,
                onOpenSync = {},
                onOpenSyncSettings = {},
                onOpenDataStorage = {},
                onOpenServerNotifications = {},
                onOpenAccessibility = {},
                onOpenPrivacy = {},
                onOpenAbout = {},
                onDisconnect = {},
                cleartextConnection = cleartextConnection,
                cleartextAllowed = cleartextAllowed,
                onRequireHttps = onRequireHttps,
            )
        }
    }

    @Test
    fun row_is_hidden_for_an_https_connection() {
        screen(cleartextConnection = false)

        composeRule.onNodeWithText("Unencrypted (HTTP)").assertDoesNotExist()
    }

    @Test
    fun require_https_confirmation_flips_the_connection() {
        var required = 0
        screen(cleartextConnection = true, onRequireHttps = { required++ })

        composeRule.onNodeWithText("Unencrypted (HTTP)").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Require HTTPS").performScrollTo().performClick()
        composeRule.onNodeWithText("Require HTTPS?").assertIsDisplayed()
        composeRule.onNodeWithText("OK").performClick()

        assertEquals(1, required)
    }

    @Test
    fun a_blocked_connection_explains_why() {
        screen(cleartextConnection = true, cleartextAllowed = false)

        composeRule.onNodeWithText("Unencrypted (HTTP)").performScrollTo().assertIsDisplayed()
        composeRule
            .onNodeWithText("HTTPS required", substring = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("Require HTTPS").assertDoesNotExist()
    }
}
