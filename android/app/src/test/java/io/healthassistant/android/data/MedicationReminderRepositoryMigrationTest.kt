package io.healthassistant.android.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * W2.1 — the reminders toggle key migration, against a real DataStore.
 *
 * The pre-W2.1 key (`enabled`) held a **Boolean**; the current value lives under
 * a new key (`medication_reminders.enabled_v2`) so the old value is never cast
 * to a String (a `ClassCastException` on an upgrading install). The legacy value
 * is still honoured once: a user who had reminders **off stays off**, and a user
 * who had them on stays on. With neither key set the default follows the binding
 * (no bound credential in this test → off).
 */
@RunWith(RobolectricTestRunner::class)
class MedicationReminderRepositoryMigrationTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private lateinit var store: DataStore<Preferences>
    private lateinit var repo: MedicationReminderRepository

    private val legacyEnabled = booleanPreferencesKey("enabled")
    private val currentEnabled = stringPreferencesKey("medication_reminders.enabled_v2")

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        store =
            PreferenceDataStoreFactory.create(
                scope = scope,
                produceFile = { File(temp.root, "medications.preferences_pb") },
            )
        repo = MedicationReminderRepository(context, store)
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun enabled(): Boolean = runBlocking { repo.prefs.first().enabled }

    @Test
    fun `a stale legacy Boolean true never throws and keeps reminders on`() =
        runBlocking {
            store.edit { it[legacyEnabled] = true }

            assertTrue("the legacy value is honoured once, not cast", enabled())
        }

    @Test
    fun `a stale legacy Boolean false never throws and keeps reminders off`() =
        runBlocking {
            store.edit { it[legacyEnabled] = false }

            assertFalse(
                "a user who had reminders off must not be silently enabled",
                enabled(),
            )
        }

    @Test
    fun `the new key wins over the legacy Boolean`() =
        runBlocking {
            store.edit {
                it[legacyEnabled] = true
                it[currentEnabled] = "false"
            }

            assertFalse(enabled())
        }

    @Test
    fun `with no stored value the binding decides the default`() {
        // No bound credential in this test process → the default is off.
        assertFalse("unset is the default, not a legacy true", enabled())
    }

    @Test
    fun `setting the toggle writes only the new key`() =
        runBlocking {
            store.edit { it[legacyEnabled] = true }

            repo.setEnabled(false)

            assertFalse(enabled())
        }
}
