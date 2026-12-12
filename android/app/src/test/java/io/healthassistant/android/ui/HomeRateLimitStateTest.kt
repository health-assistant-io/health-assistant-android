package io.healthassistant.android.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A 429 is "slow down", not "no data": while the Retry-After window is open
 * the dashboard must render the retrying state, never the empty claim.
 * Non-429 paths keep their previous meaning.
 */
class HomeRateLimitStateTest {
    @Test
    fun `a rate limited empty dashboard is retrying not empty`() {
        assertEquals(
            HomeContentPhase.RATE_LIMITED,
            homeContentPhase(loading = false, readingCount = 0, rateLimited = true),
        )
    }

    @Test
    fun `cached content still wins over the retrying state`() {
        assertEquals(
            HomeContentPhase.CONTENT,
            homeContentPhase(loading = false, readingCount = 2, rateLimited = true),
        )
    }

    @Test
    fun `a non-429 failure keeps the empty and loading phases unchanged`() {
        assertEquals(
            HomeContentPhase.EMPTY,
            homeContentPhase(loading = false, readingCount = 0, rateLimited = false),
        )
        assertEquals(
            HomeContentPhase.LOADING,
            homeContentPhase(loading = true, readingCount = 0, rateLimited = false),
        )
    }
}
