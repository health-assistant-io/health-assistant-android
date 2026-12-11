package io.healthassistant.android.ui.navigation

import android.content.Intent
import io.healthassistant.android.widget.WidgetDeepLinks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * W3.6 route gate: SIMPLE mode is a destination gate, not just a UI filter. An
 * exported-intent route (the widget/notification path) to an advanced surface
 * is refused and falls back to Home with a notice; Advanced keeps the route.
 */
@RunWith(RobolectricTestRunner::class)
class OpenRouteGateTest {
    private fun routeFromIntent(route: String): String {
        val intent = Intent().putExtra(WidgetDeepLinks.EXTRA_OPEN_ROUTE, route)
        return WidgetDeepLinks.openRoute(intent) ?: error("route missing from intent")
    }

    @Test
    fun simple_mode_refuses_the_new_records_surfaces() {
        listOf(
            HATab.Family.route,
            HATab.Timeline.route,
            HARoutes.DOCUMENTS,
            HARoutes.SEARCH,
            HARoutes.DOCTORS,
        ).forEach { route ->
            val resolved = resolveOpenRoute(routeFromIntent(route), simpleMode = true)
            assertTrue("$route must be refused in SIMPLE", resolved.blocked)
            assertEquals("$route must fall back to Home", HATab.Home.route, resolved.route)
        }
    }

    @Test
    fun simple_mode_refuses_advanced_profile_surfaces() {
        listOf(
            HARoutes.SYNC,
            HARoutes.SYNC_SETTINGS,
            HARoutes.DATA_STORAGE,
            HARoutes.NOTIFICATIONS_SETTINGS,
            HARoutes.ACCESSIBILITY,
            HARoutes.OVERVIEW,
        ).forEach { route ->
            assertTrue("$route must be refused in SIMPLE", resolveOpenRoute(routeFromIntent(route), simpleMode = true).blocked)
        }
    }

    @Test
    fun simple_mode_allows_the_daily_loop_routes() {
        listOf(
            HATab.Home.route,
            HATab.Records.route,
            HATab.Profile.route,
            HARoutes.MEDICATIONS,
            HARoutes.INBOX,
            HARoutes.biomarkerDetail("8867-4"),
        ).forEach { route ->
            val resolved = resolveOpenRoute(routeFromIntent(route), simpleMode = true)
            assertFalse("$route must stay reachable in SIMPLE", resolved.blocked)
            assertEquals(route, resolved.route)
        }
    }

    @Test
    fun advanced_mode_allows_the_same_intent() {
        val resolved = resolveOpenRoute(routeFromIntent(HATab.Family.route), simpleMode = false)
        assertFalse(resolved.blocked)
        assertEquals(HATab.Family.route, resolved.route)
    }
}
