package io.healthassistant.android.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * W1.3: the background-read setting is not write-only. The pure decision seam
 * is pinned for every input, and a source assertion proves `SyncWorker` calls
 * it with the persisted setting instead of inlining a truthy gate.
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
            BackgroundReadPolicy.decideSyncRead(
                isForeground = false,
                backgroundReadsEnabled = true,
                backgroundReadsGranted = true,
                apiLevel = 35,
            ),
        )
        assertFalse(
            "the persisted setting must be able to stop the worker",
            BackgroundReadPolicy.decideSyncRead(
                isForeground = false,
                backgroundReadsEnabled = false,
                backgroundReadsGranted = true,
                apiLevel = 35,
            ),
        )
        assertFalse(
            "a missing system grant must stop the worker",
            BackgroundReadPolicy.decideSyncRead(
                isForeground = false,
                backgroundReadsEnabled = true,
                backgroundReadsGranted = false,
                apiLevel = 35,
            ),
        )
    }

    @Test
    fun foreground_reads_and_older_android_versions_do_not_need_the_grant() {
        assertTrue(
            BackgroundReadPolicy.decideSyncRead(
                isForeground = true,
                backgroundReadsEnabled = false,
                backgroundReadsGranted = false,
                apiLevel = 35,
            ),
        )
        assertTrue(
            BackgroundReadPolicy.decideSyncRead(
                isForeground = false,
                backgroundReadsEnabled = false,
                backgroundReadsGranted = false,
                apiLevel = 34,
            ),
        )
    }

    @Test
    fun worker_calls_the_decision_seam_with_the_persisted_setting() {
        val source =
            sourceFile("src/main/java/io/healthassistant/android/work/SyncWorker.kt").readText()

        assertTrue(
            "the worker must call BackgroundReadPolicy.decideSyncRead, not inline a gate",
            source.contains("BackgroundReadPolicy.decideSyncRead("),
        )
        assertTrue(
            "the persisted setting must be an input",
            source.contains("backgroundReadsEnabled = settings?.backgroundReadsEnabled == true"),
        )
        assertTrue(
            "the system grant must be an input",
            source.contains("backgroundReadsGranted = backgroundReadsGranted"),
        )
        assertTrue(
            "the API level must be an input",
            source.contains("apiLevel = Build.VERSION.SDK_INT"),
        )
    }

    private fun sourceFile(path: String): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null) {
            val candidate = File(dir, path)
            if (candidate.isFile) return candidate
            dir = dir.parentFile
        }
        error("source file not found: $path (from ${System.getProperty("user.dir")})")
    }
}
