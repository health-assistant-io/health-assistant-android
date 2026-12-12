package io.healthassistant.android.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SummaryRouteRescopeTest {
    @Test
    fun `the first composition is not a rescope`() {
        assertFalse(shouldRescope(previousConnectionId = null, connectionId = "connection-a"))
    }

    @Test
    fun `the same connection does not rescope`() {
        assertFalse(shouldRescope(previousConnectionId = "connection-a", connectionId = "connection-a"))
    }

    @Test
    fun `a changed connection id rescopes the summary`() {
        assertTrue(shouldRescope(previousConnectionId = "connection-a", connectionId = "connection-b"))
    }
}
