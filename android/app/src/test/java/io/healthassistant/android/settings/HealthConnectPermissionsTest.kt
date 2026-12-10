package io.healthassistant.android.settings

import io.healthassistant.shared.healthconnect.HcType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * BUG-031 guard: every Health Connect type the app reads must have a declared
 * runtime permission AND a Settings row, and the history permission must be
 * declared on its own. The background-read permission is deliberately absent
 * (deferred to W1) — declaring it silently would widen the app's reach.
 */
class HealthConnectPermissionsTest {
    private val manifest: String by lazy { sourceFile("src/main/AndroidManifest.xml").readText() }
    private val settingsScreen: String by lazy {
        sourceFile("src/main/java/io/healthassistant/android/settings/SyncSettingsScreen.kt").readText()
    }

    private fun declaredHealthPermissions(): Set<String> =
        Regex("""android:name="(android\.permission\.health\.[A-Z0-9_]+)""")
            .findAll(manifest)
            .map { it.groupValues[1] }
            .toSet()

    @Test
    fun history_permission_is_declared_and_mapped() {
        val declared = declaredHealthPermissions()

        assertTrue(
            "READ_HEALTH_DATA_HISTORY must be declared for BUG-031",
            HealthConnectPermissions.HISTORY in declared,
        )
        assertTrue(
            "the history grant must be part of the app's read-permission table",
            HealthConnectPermissions.HISTORY in HealthConnectPermissions.allReadPermissions,
        )
    }

    @Test
    fun background_read_permission_is_not_declared() {
        assertFalse(
            "background reads are deferred to W1 and must not be requested here",
            declaredHealthPermissions().any { it.contains("IN_BACKGROUND") },
        )
    }

    @Test
    fun every_type_has_a_declared_permission_and_a_settings_row() {
        val mappedByType = HcType.entries.map(HealthConnectPermissions::forType).toSet()

        assertEquals(
            "the manifest must declare exactly the per-type permissions plus history",
            mappedByType + HealthConnectPermissions.HISTORY,
            declaredHealthPermissions(),
        )
        assertEquals(
            "every HC type must map to a permission",
            HcType.entries.size,
            HcType.entries.count { HealthConnectPermissions.forType(it).isNotBlank() },
        )
        assertTrue(
            "the settings screen must render every type in its named group",
            settingsScreen.contains("HcType.entries.groupBy"),
        )
        assertTrue(
            "each settings row must resolve its own permission",
            settingsScreen.contains("HealthConnectPermissions.forType(type)"),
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
