package io.healthassistant.android.ui

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.healthassistant.shared.onboarding.ConnectionCredential
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The manual connect path must refuse a cleartext `http://` address with the
 * HTTPS explanation — and never call the connect callback, so no request is
 * dialled (the platform network-security policy would block it anyway).
 */
@RunWith(RobolectricTestRunner::class)
class OnboardingCleartextTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val uuid = "123e4567-e89b-42d3-a456-426614174000"
    private val secret = "0123456789abcdef"

    @Test
    fun cleartext_manual_address_shows_the_https_reason_and_never_connects() {
        val connects = mutableListOf<ConnectionCredential>()
        val vm = OnboardingViewModel(null, connect = { connects.add(it) })
        composeRule.setContent {
            val state by vm.state.collectAsState()
            OnboardingScreen(
                state = state,
                onScan = {},
                onCodeChange = vm::onCodeChange,
                onSubmitCode = { vm.submitCode(state.code.trim()) },
                onToggleManual = vm::toggleManual,
                onManualBaseChange = vm::onManualBaseChange,
                onManualIdChange = vm::onManualIdChange,
                onManualSecretChange = vm::onManualSecretChange,
                onSubmitManual = vm::submitManual,
            )
        }
        composeRule.runOnIdle {
            vm.toggleManual()
            vm.onManualBaseChange("http://10.0.2.2:8000")
            vm.onManualIdChange(uuid)
            vm.onManualSecretChange(secret)
        }

        composeRule
            .onNode(hasText("Connect with these details") and hasClickAction())
            .performScrollTo()
            .performClick()

        assertTrue(connects.isEmpty())
        composeRule
            .onNodeWithText("Health data must not travel unencrypted", substring = true)
            .performScrollTo()
            .assertIsDisplayed()
    }
}
