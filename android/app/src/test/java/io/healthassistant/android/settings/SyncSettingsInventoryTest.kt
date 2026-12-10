package io.healthassistant.android.settings

import androidx.datastore.preferences.core.Preferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Modifier

/**
 * BUG-017 / H9 / W1.3: `SyncSettings` must contain only settings that a real
 * consumer reads. `backgroundReadsEnabled` returned with the real Android 15
 * background-read permission and is read by `SyncWorker` through
 * `BackgroundReadPolicy`; `batteryOptimizationWhitelisted` is live `PowerManager`
 * state, not a stored setting. Reflect over the data class so a new
 * stored-but-ignored field fails here instead of shipping.
 */
class SyncSettingsInventoryTest {
    /** Every remaining field and the production consumer that reads it. */
    private val consumers =
        mapOf(
            "sourceEnabled" to "SourceRegistry.isEnabled",
            "enabledTypes" to "SyncWorker",
            "syncIntervalMinutes" to "SyncScheduler / periodicSyncAction",
            "backgroundReadsEnabled" to "SyncWorker / BackgroundReadPolicy",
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
        assertTrue(
            "W1.3 reintroduces backgroundReadsEnabled with a real consumer",
            "backgroundReadsEnabled" in fields,
        )
    }

    @Test
    fun `battery whitelist is live system state, never a stored setting`() {
        assertFalse(
            "batteryOptimizationWhitelisted is read from PowerManager each composition — a stored flag would be write-only",
            "batteryOptimizationWhitelisted" in instanceFieldNames(),
        )
        val storedKeys = storedPreferenceKeys()
        assertTrue("expected the repository to expose its DataStore keys", storedKeys.isNotEmpty())
        assertFalse(
            "the battery whitelist must not have a DataStore key: $storedKeys",
            storedKeys.any { it.contains("battery") },
        )
    }

    private fun instanceFieldNames(): Set<String> =
        SyncSettings::class.java.declaredFields
            .filterNot { Modifier.isStatic(it.modifiers) }
            .map { it.name }
            .filterNot { it.startsWith('$') }
            .toSet()

    /** Names of the private DataStore keys declared in [SyncSettingsRepository]'s companion. */
    private fun storedPreferenceKeys(): Set<String> {
        val companion =
            SyncSettingsRepository::class.java
                .getDeclaredField("Companion")
                .apply { isAccessible = true }
                .get(null)
        return companion.javaClass.declaredMethods
            .filter { it.parameterCount == 0 && Preferences.Key::class.java.isAssignableFrom(it.returnType) }
            .map { (it.invoke(companion) as Preferences.Key<*>).name }
            .toSet()
    }
}
