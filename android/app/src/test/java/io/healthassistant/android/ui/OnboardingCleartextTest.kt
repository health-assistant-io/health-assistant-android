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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Cleartext onboarding: a private `http://` address is an offer with the
 * consequence spelled out, not a dead failure; a public address is refused
 * outright; `https://` never prompts.
 */
@RunWith(RobolectricTestRunner::class)
class OnboardingCleartextTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val uuid = "123e4567-e89b-42d3-a456-426614174000"
    private val secret = "0123456789abcdef"

    private fun start(baseUrl: String): Pair<OnboardingViewModel, MutableList<ConnectionCredential>> {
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
                onConfirmCleartext = vm::confirmCleartext,
                onCancelCleartext = vm::cancelCleartext,
            )
        }
        composeRule.runOnIdle {
            vm.toggleManual()
            vm.onManualBaseChange(baseUrl)
            vm.onManualIdChange(uuid)
            vm.onManualSecretChange(secret)
        }
        composeRule
            .onNode(hasText("Connect with these details") and hasClickAction())
            .performScrollTo()
            .performClick()
        return vm to connects
    }

    @Test
    fun private_http_shows_the_consequence_and_continues_only_on_confirm() {
        val (_, connects) = start("http://10.0.2.2:8000")

        assertTrue(connects.isEmpty())
        composeRule
            .onNodeWithText("This server uses HTTP.")
            .assertIsDisplayed()
        composeRule
            .onNodeWithText("confidentiality is not", substring = true)
            .assertIsDisplayed()

        composeRule.onNodeWithText("Continue anyway").performClick()

        assertEquals(1, connects.size)
        assertEquals("http://10.0.2.2:8000", connects[0].baseUrl)
        assertTrue(connects[0].allowCleartext)
    }

    @Test
    fun https_connects_without_the_consent_prompt() {
        val (_, connects) = start("https://ha.example.com")

        composeRule.onNodeWithText("This server uses HTTP.").assertDoesNotExist()
        assertEquals(1, connects.size)
        assertTrue(!connects[0].allowCleartext)
    }

    @Test
    fun public_http_is_refused_as_a_public_address() {
        val (_, connects) = start("http://ha.example.com")

        assertTrue(connects.isEmpty())
        composeRule.onNodeWithText("This server uses HTTP.").assertDoesNotExist()
        composeRule
            .onNodeWithText("This is a public address", substring = true)
            .performScrollTo()
            .assertIsDisplayed()
    }
}
