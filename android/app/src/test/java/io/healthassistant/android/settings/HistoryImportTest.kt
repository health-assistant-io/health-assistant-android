package io.healthassistant.android.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * BUG-031: the coverage the app advertises must match the grant. With the
 * history permission the chosen window is really read; without it Health
 * Connect only exposes the from-install window and the app must say so.
 */
class HistoryImportTest {
    private val installMs = 1_700_000_000_000L
    private val sixMonthsAgoMs = installMs - 180L * 24 * 60 * 60 * 1000
    private val afterInstallMs = installMs + 7L * 24 * 60 * 60 * 1000

    @Test
    fun granted_history_imports_the_requested_window() {
        val coverage =
            HistoryImport.decideCoverage(
                historyPermissionGranted = true,
                requestedFloorMs = sixMonthsAgoMs,
                installMs = installMs,
            )

        assertEquals(sixMonthsAgoMs, coverage.fromMs)
        assertTrue(coverage.mayIncludeHistoryOlderThanInstall)
    }

    @Test
    fun denied_history_keeps_the_from_install_window() {
        val coverage =
            HistoryImport.decideCoverage(
                historyPermissionGranted = false,
                requestedFloorMs = sixMonthsAgoMs,
                installMs = installMs,
            )

        assertEquals(installMs, coverage.fromMs)
        assertFalse(coverage.mayIncludeHistoryOlderThanInstall)
    }

    @Test
    fun a_window_after_install_does_not_claim_pre_install_data() {
        val coverage =
            HistoryImport.decideCoverage(
                historyPermissionGranted = true,
                requestedFloorMs = afterInstallMs,
                installMs = installMs,
            )

        assertEquals(afterInstallMs, coverage.fromMs)
        assertFalse(coverage.mayIncludeHistoryOlderThanInstall)
    }
}
