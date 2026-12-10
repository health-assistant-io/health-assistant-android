package io.healthassistant.android.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * W1.3: the background-read setting is not write-only — the worker's read gate
 * consults it (through [BackgroundReadPolicy]) together with the real system
 * permission. Foreground reads never need the Android 15 grant.
 */
class BackgroundReadTest {
    @Test
    fun background_permission_exists_only_on_android_15_and_later() {
        assertFalse(BackgroundReadPermission.isSupported(34))
        assertTrue(BackgroundReadPermission.isSupported(35))
        assertTrue(BackgroundReadPermission.isSupported(36))
    }

    @Test
    fun the_setting_gates_a_background_read_when_the_permission_is_required() {
        assertTrue(
            "enabled + granted reads in the background",
            BackgroundReadPolicy.canRead(
                isForeground = false,
                enabled = true,
                permissionRequired = true,
                permissionGranted = true,
            ),
        )
        assertFalse(
            "the persisted setting must be able to stop the worker",
            BackgroundReadPolicy.canRead(
                isForeground = false,
                enabled = false,
                permissionRequired = true,
                permissionGranted = true,
            ),
        )
        assertFalse(
            "a missing system grant must stop the worker",
            BackgroundReadPolicy.canRead(
                isForeground = false,
                enabled = true,
                permissionRequired = true,
                permissionGranted = false,
            ),
        )
    }

    @Test
    fun foreground_reads_and_older_android_versions_do_not_need_the_grant() {
        assertTrue(
            BackgroundReadPolicy.canRead(
                isForeground = true,
                enabled = false,
                permissionRequired = true,
                permissionGranted = false,
            ),
        )
        assertTrue(
            BackgroundReadPolicy.canRead(
                isForeground = false,
                enabled = false,
                permissionRequired = false,
                permissionGranted = false,
            ),
        )
    }
}
