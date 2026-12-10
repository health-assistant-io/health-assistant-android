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

    @Test
    fun the_history_grant_opens_the_named_ninety_day_import_window() {
        val nowMs = installMs + 400L * DAY_MS

        assertEquals(nowMs - 90 * DAY_MS, HistoryImport.importFloor(nowMs, historyPermissionGranted = true))
        assertTrue(HistoryImport.isSupported(34))
        assertFalse("Android 13 has no history permission", HistoryImport.isSupported(33))
    }

    @Test
    fun without_the_grant_the_import_caps_at_thirty_days() {
        val nowMs = installMs + 400L * DAY_MS

        val coverage =
            HistoryImport.coverageFor(
                nowMs = nowMs,
                historyPermissionGranted = false,
                installMs = installMs,
            )

        assertEquals(nowMs - 30 * DAY_MS, coverage.fromMs)
        assertFalse(coverage.mayIncludeHistoryOlderThanInstall)
    }

    @Test
    fun a_recent_install_keeps_its_own_floor_without_the_grant() {
        val installMs = 1_700_000_000_000L
        val nowMs = installMs + 3L * DAY_MS

        val coverage =
            HistoryImport.coverageFor(
                nowMs = nowMs,
                historyPermissionGranted = false,
                installMs = installMs,
            )

        assertEquals(installMs, coverage.fromMs)
    }

    @Test
    fun granted_coverage_can_reach_pre_install_history() {
        val nowMs = installMs + 5L * DAY_MS

        val coverage =
            HistoryImport.coverageFor(
                nowMs = nowMs,
                historyPermissionGranted = true,
                installMs = installMs,
            )

        assertEquals(nowMs - 90 * DAY_MS, coverage.fromMs)
        assertTrue(coverage.mayIncludeHistoryOlderThanInstall)
    }

    @Test
    fun backfill_progress_is_bounded_and_zero_before_any_checkpoint() {
        val from = 1_000L
        val now = 1_000L + 90 * DAY_MS

        assertEquals(0f, BackfillProgress.fraction(from, null, now), 0.0001f)
        assertEquals(0f, BackfillProgress.fraction(from, from, now), 0.0001f)
        assertEquals(0.5f, BackfillProgress.fraction(from, from + 45 * DAY_MS, now), 0.0001f)
        assertEquals(1f, BackfillProgress.fraction(from, now + DAY_MS, now), 0.0001f)
    }

    private companion object {
        const val DAY_MS = 24L * 60L * 60L * 1000L
    }
}
