package io.healthassistant.android.settings

import io.healthassistant.shared.healthconnect.HcGroup
import io.healthassistant.shared.healthconnect.HcType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * BUG-031 / W1.3 guard: every Health Connect type the app reads must have a
 * declared runtime permission AND a Settings row. The history and Android 15
 * background-read grants are declared and requested on their own. W1.3 also
 * maps a partial grant to the denied types so the repair action can re-request
 * only those permissions.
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
    fun background_read_permission_is_declared_and_requested() {
        val declared = declaredHealthPermissions()

        assertTrue(
            "W1.3 must declare READ_HEALTH_DATA_IN_BACKGROUND",
            HealthConnectPermissions.BACKGROUND_READ in declared,
        )
        assertTrue(
            "the background grant must be part of the app's read-permission table",
            HealthConnectPermissions.BACKGROUND_READ in HealthConnectPermissions.allReadPermissions,
        )
    }

    @Test
    fun declared_permissions_equal_the_requested_inventory() {
        val raw =
            Regex("""android:name="(android\.permission\.health\.[A-Z0-9_]+)""")
                .findAll(manifest)
                .map { it.groupValues[1] }
                .toList()
        assertEquals("a duplicate manifest declaration must fail", raw.size, raw.toSet().size)
        assertEquals(
            "every declared health permission must be requested (and vice versa)",
            HealthConnectPermissions.allReadPermissions,
            raw.toSet(),
        )
    }

    @Test
    fun partial_grant_maps_to_denied_types_and_only_missing_permissions() {
        val granted = setOf(HealthConnectPermissions.forType(HcType.STEPS))
        val enabled = setOf(HcType.STEPS, HcType.SLEEP_DURATION)

        val denied = HealthConnectPermissions.deniedTypes(enabled, granted)

        assertEquals("only the denied type is surfaced", setOf(HcType.SLEEP_DURATION), denied)
        assertFalse("a granted type must not be reported as denied", HcType.STEPS in denied)
        assertEquals(
            "repair requests only the missing permission",
            setOf(HealthConnectPermissions.forType(HcType.SLEEP_DURATION)),
            HealthConnectPermissions.missingPermissions(enabled, granted),
        )
    }

    @Test
    fun types_sharing_a_permission_produce_one_repair_request() {
        val enabled = setOf(HcType.BLOOD_PRESSURE_SYS, HcType.BLOOD_PRESSURE_DIA)

        assertEquals(
            "the two BP halves share READ_BLOOD_PRESSURE",
            setOf(HealthConnectPermissions.forType(HcType.BLOOD_PRESSURE_SYS)),
            HealthConnectPermissions.missingPermissions(enabled, emptySet()),
        )
    }

    @Test
    fun onboarding_bulk_request_excludes_cycle() {
        val cyclePermissions =
            HcType.entries
                .filter { it.group == HcGroup.CYCLE }
                .map(HealthConnectPermissions::forType)
                .toSet()

        assertTrue("the cycle permission must still be modelled", cyclePermissions.isNotEmpty())
        assertTrue(
            "onboarding must never ask for a cycle permission",
            HealthConnectPermissions.onboardingPermissions.intersect(cyclePermissions).isEmpty(),
        )
        assertTrue(
            "READ_MENSTRUATION must not be in the onboarding request",
            "android.permission.health.READ_MENSTRUATION" !in HealthConnectPermissions.onboardingPermissions,
        )
    }

    @Test
    fun cycle_stays_opt_in_through_its_settings_toggle() {
        val cycleTypes = HcType.entries.filter { it.group == HcGroup.CYCLE }.toSet()

        cycleTypes.forEach {
            assertFalse("cycle type must not be enabled by onboarding", it in HealthConnectPermissions.onboardingTypes)
            assertTrue("the settings row must still map its permission", HealthConnectPermissions.forType(it).isNotBlank())
        }
        assertEquals(
            "the per-type settings toggle requests the cycle permission explicitly",
            setOf(HealthConnectPermissions.forType(HcType.MENSTRUAL_FLOW)),
            HealthConnectPermissions.missingPermissions(setOf(HcType.MENSTRUAL_FLOW), emptySet()),
        )
        assertTrue(
            "the settings screen must still render every type row",
            settingsScreen.contains("HealthConnectPermissions.forType(type)"),
        )
    }

    @Test
    fun every_type_has_a_declared_permission_and_a_settings_row() {
        val mappedByType = HcType.entries.map(HealthConnectPermissions::forType).toSet()

        assertEquals(
            "the manifest must declare exactly the per-type permissions plus history and background",
            mappedByType + HealthConnectPermissions.HISTORY + HealthConnectPermissions.BACKGROUND_READ,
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
