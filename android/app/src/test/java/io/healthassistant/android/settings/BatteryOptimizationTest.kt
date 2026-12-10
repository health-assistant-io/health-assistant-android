package io.healthassistant.android.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * BUG-017: the battery-optimization "toggle" must reflect the real system state
 * and choose a reachable screen. The fake provider is just the resolved-intent
 * booleans — resolution itself is device-only.
 */
class BatteryOptimizationTest {
    private fun decide(
        ignoring: Boolean = false,
        canRequest: Boolean = false,
        canOpenSystem: Boolean = false,
        hasOem: Boolean = false,
    ) = BatteryOptimization.decide(
        isIgnoringBatteryOptimizations = ignoring,
        canRequestExemption = canRequest,
        canOpenSystemSettings = canOpenSystem,
        hasOemSettings = hasOem,
    )

    @Test
    fun an_exempt_app_is_reported_as_whitelisted_with_nothing_to_open() {
        val status = decide(ignoring = true, canRequest = true, canOpenSystem = true)

        assertTrue(status.isIgnoringBatteryOptimizations)
        assertEquals(BatteryOptimization.Action.NONE, status.action)
    }

    @Test
    fun the_exemption_prompt_is_preferred_when_it_resolves() {
        val status = decide(canRequest = true, canOpenSystem = true, hasOem = true)

        assertFalse(status.isIgnoringBatteryOptimizations)
        assertEquals(BatteryOptimization.Action.REQUEST_EXEMPTION, status.action)
    }

    @Test
    fun the_system_settings_list_is_the_first_fallback() {
        val status = decide(canOpenSystem = true, hasOem = true)

        assertEquals(BatteryOptimization.Action.OPEN_SYSTEM_SETTINGS, status.action)
    }

    @Test
    fun the_oem_screen_is_used_when_the_standard_intents_are_missing() {
        val status = decide(hasOem = true)

        assertEquals(BatteryOptimization.Action.OPEN_OEM_SETTINGS, status.action)
    }

    @Test
    fun nothing_resolvable_is_reported_instead_of_a_dead_tap() {
        val status = decide()

        assertFalse(status.isIgnoringBatteryOptimizations)
        assertEquals(BatteryOptimization.Action.NONE, status.action)
    }
}
