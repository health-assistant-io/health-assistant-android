package io.healthassistant.android.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.healthassistant.shared.healthconnect.HcType
import io.healthassistant.shared.source.HcAvailability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Phase B gate: the Sync settings Compose screen renders all controls (plan §4)
 * and routes toggle intent correctly — enabling a type requests its Health
 * Connect permission; disabling a type persists directly. Uses `setContent` on
 * `MainActivity` (the repo's established Compose-test pattern, see
 * `DashboardScreenTest`/`OnboardingScreenTest`) so it stays independent of
 * AppRoot's nav state. NOTE: on MIUI/POCO this requires the "background
 * activity launch" / MIUI-optimization toggle to be enabled, otherwise
 * `ActivityScenario.launch` is blocked — same constraint as the other Compose
 * UI tests in this module.
 */
class SyncSettingsScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleSettings() =
        SyncSettings(
            sourceEnabled = mapOf(SyncSettings.SOURCE_HEALTH_CONNECT to true),
            enabledTypes = setOf(HcType.HEART_RATE),
            syncIntervalMinutes = 60,
        )

    @Test
    fun shows_title_and_all_controls() {
        composeRule.setContent {
            SyncSettingsScreen(
                settings = sampleSettings(),
                sourceAvailability = HcAvailability.AVAILABLE,
                syncedCounts = mapOf(HcType.HEART_RATE to 42),
                onToggleSource = {},
                onToggleType = { _, _ -> },
                onRequestTypePermission = { _, _ -> },
                onSetInterval = {},
                onRequestBatteryWhitelist = {},
                onSetHistoryWindow = {},
                onResetCursors = {},
                onBack = {},
            )
        }

        composeRule.onNodeWithText("Sync settings").assertIsDisplayed()
        // Source card.
        composeRule.onNodeWithText("Health Connect").assertIsDisplayed()
        composeRule.onNodeWithText("Connected · 1 types enabled").assertIsDisplayed()
        // Frequency.
        composeRule.onNodeWithText("Sync frequency").assertIsDisplayed()
        composeRule.onNodeWithText("Every hour").assertIsDisplayed()
        composeRule.onNodeWithText("Manual only").assertIsDisplayed()
        // Data types — HR enabled with count, Weight off. Below the fold on the
        // test viewport, so scroll each into view first.
        composeRule.onNodeWithText("Data types (Health Connect)").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("42 synced").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("8867-4 · loinc").performScrollTo().assertIsDisplayed()
        // Advanced section header.
        composeRule.onNodeWithText("Advanced").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun toggling_disabled_type_requests_permission() {
        val requested = mutableListOf<Set<String>>()
        var requestedType: HcType? = null
        var toggled: Pair<HcType, Boolean>? = null

        composeRule.setContent {
            SyncSettingsScreen(
                settings = sampleSettings(), // Weight is OFF
                sourceAvailability = HcAvailability.AVAILABLE,
                syncedCounts = emptyMap(),
                onToggleSource = {},
                onToggleType = { type, on -> toggled = type to on },
                onRequestTypePermission = { type, perms ->
                    requestedType = type
                    requested += perms
                },
                onSetInterval = {},
                onRequestBatteryWhitelist = {},
                onSetHistoryWindow = {},
                onResetCursors = {},
                onBack = {},
            )
        }

        composeRule.onNodeWithText("Weight").performScrollTo().performClick()

        assertEquals(1, requested.size)
        assertEquals(HcType.WEIGHT, requestedType)
        assertTrue(HealthConnectPermissions.forType(HcType.WEIGHT) in requested.first())
        // Toggling ON must NOT persist directly — the Route owns that after grant.
        assertNull(toggled)
    }

    @Test
    fun toggling_enabled_type_off_persists_directly() {
        val requested = mutableListOf<Set<String>>()
        var toggled: Pair<HcType, Boolean>? = null

        composeRule.setContent {
            SyncSettingsScreen(
                settings = sampleSettings(), // Heart Rate is ON
                sourceAvailability = HcAvailability.AVAILABLE,
                syncedCounts = emptyMap(),
                onToggleSource = {},
                onToggleType = { type, on -> toggled = type to on },
                onRequestTypePermission = { _, perms -> requested += perms },
                onSetInterval = {},
                onRequestBatteryWhitelist = {},
                onSetHistoryWindow = {},
                onResetCursors = {},
                onBack = {},
            )
        }

        composeRule.onNodeWithText("Heart Rate").performScrollTo().performClick()

        assertEquals(HcType.HEART_RATE to false, toggled)
        // Disabling does not need a permission request.
        assertTrue(requested.isEmpty())
    }

    @Test
    fun selecting_interval_invokes_callback() {
        var chosen: Int? = null
        composeRule.setContent {
            SyncSettingsScreen(
                settings = sampleSettings().copy(syncIntervalMinutes = 15),
                sourceAvailability = HcAvailability.AVAILABLE,
                syncedCounts = emptyMap(),
                onToggleSource = {},
                onToggleType = { _, _ -> },
                onRequestTypePermission = { _, _ -> },
                onSetInterval = { chosen = it },
                onRequestBatteryWhitelist = {},
                onSetHistoryWindow = {},
                onResetCursors = {},
                onBack = {},
            )
        }

        composeRule.onNodeWithText("Every 30 minutes").performClick()

        assertEquals(30, chosen)
    }
}
