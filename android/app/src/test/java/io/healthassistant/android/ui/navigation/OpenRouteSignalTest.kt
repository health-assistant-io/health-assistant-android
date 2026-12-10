package io.healthassistant.android.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** A repeated tap on the same notification must be a new navigation request,
 *  not a duplicate swallowed by an unchanged state value. */
class OpenRouteSignalTest {
    @Test
    fun `two identical taps with a navigation in between reach the destination twice`() {
        val signal = OpenRouteSignal()
        val navigated = mutableListOf<String>()
        var handledToken = -1L

        fun applyNavigationEffect() {
            signal.request?.let { request ->
                if (request.token != handledToken) {
                    handledToken = request.token
                    navigated += request.route
                }
            }
        }

        signal.offer(HARoutes.MEDICATIONS)
        val firstToken = signal.request!!.token
        applyNavigationEffect()
        // the user navigates away; no new signal is emitted

        signal.offer(HARoutes.MEDICATIONS)
        val secondToken = signal.request!!.token
        applyNavigationEffect()

        assertEquals(listOf(HARoutes.MEDICATIONS, HARoutes.MEDICATIONS), navigated)
        assertNotEquals(firstToken, secondToken)
    }
}
