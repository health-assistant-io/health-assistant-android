package io.healthassistant.android.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Modifier

/**
 * BUG-017 / H9: `SyncSettings` must contain only settings that a real consumer
 * reads. The dead `backgroundReadsEnabled` toggle is removed until the Android
 * 14 background-read permission ships (W1). Reflect over the data class so a
 * new stored-but-ignored field fails here instead of shipping.
 */
class SyncSettingsInventoryTest {
    /** Every remaining field and the production consumer that reads it. */
    private val consumers =
        mapOf(
            "sourceEnabled" to "SourceRegistry.isEnabled",
            "enabledTypes" to "SyncWorker",
            "syncIntervalMinutes" to "SyncScheduler / periodicSyncAction",
            "batteryOptimizationWhitelisted" to "SyncSettingsScreen (live PowerManager state)",
            "historyWindow" to "SyncWorker / SyncSettingsController",
            "historyImportFromMs" to "SyncWorker",
            "historyCoverageFromMs" to "SyncRoute",
        )

    @Test
    fun `every SyncSettings field has a consumer and no dead setting remains`() {
        val fields = instanceFieldNames()

        assertEquals(
            "Add the field's consumer to this test when adding a setting; remove it when deleting one.",
            consumers.keys,
            fields,
        )
        assertEquals(fields.size, consumers.size)
        assertTrue(consumers.values.all { it.isNotBlank() })
        assertFalse(
            "backgroundReadsEnabled has no consumer until the W1 background-read permission",
            "backgroundReadsEnabled" in fields,
        )
    }

    private fun instanceFieldNames(): Set<String> =
        SyncSettings::class.java.declaredFields
            .filterNot { Modifier.isStatic(it.modifiers) }
            .map { it.name }
            .filterNot { it.startsWith('$') }
            .toSet()
}
