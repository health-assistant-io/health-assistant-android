package io.healthassistant.android.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import io.healthassistant.shared.healthconnect.HcType
import io.healthassistant.shared.source.HcCursorCodec
import io.healthassistant.shared.source.HcCursorState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * W1.2 store migration against a real DataStore: the pre-W1.2 timestamp map is
 * merged into [HcCursorState]s, a new-format state beats its legacy value, and
 * writing a cursor removes the stale legacy key.
 */
@RunWith(RobolectricTestRunner::class)
class SyncSettingsRepositoryMigrationTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private lateinit var store: DataStore<Preferences>
    private lateinit var repo: SyncSettingsRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        store =
            PreferenceDataStoreFactory.create(
                scope = scope,
                produceFile = { File(temp.root, "sync.preferences_pb") },
            )
        repo = SyncSettingsRepository(context, store)
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun `legacy timestamps merge into walk cursors`() =
        runBlocking {
            store.edit {
                it[legacyKey(HcType.HEART_RATE)] = 5_000L
                it[legacyKey(HcType.STEPS)] = 7_000L
            }

            val cursors = repo.cursorStates.first()

            assertEquals(HcCursorState.window(5_000L), cursors[HcType.HEART_RATE])
            assertEquals(HcCursorState.window(7_000L), cursors[HcType.STEPS])
        }

    @Test
    fun `a new-format state wins over a stale legacy timestamp`() =
        runBlocking {
            val current = HcCursorState.token("t1", confirmedMs = 9_000L)
            store.edit {
                it[legacyKey(HcType.HEART_RATE)] = 5_000L
                it[stateKey(HcType.HEART_RATE)] = HcCursorCodec.encode(current)
            }

            assertEquals(current, repo.cursorStates.first()[HcType.HEART_RATE])
        }

    @Test
    fun `background reads setting round-trips`() =
        runBlocking {
            assertTrue("defaults on (subject to the system grant)", repo.current().backgroundReadsEnabled)

            repo.setBackgroundReadsEnabled(false)

            assertFalse(repo.current().backgroundReadsEnabled)
        }

    @Test
    fun `writing a cursor removes the legacy key`() =
        runBlocking {
            store.edit { it[legacyKey(HcType.HEART_RATE)] = 5_000L }

            repo.setCursorState(HcType.HEART_RATE, HcCursorState.token("t2", confirmedMs = 9_000L))

            val prefs = store.data.first()
            assertNull(prefs[legacyKey(HcType.HEART_RATE)])
            assertEquals(HcCursorState.token("t2", confirmedMs = 9_000L), repo.cursorStates.first()[HcType.HEART_RATE])
        }

    private fun legacyKey(type: HcType) = longPreferencesKey("cursor_${type.name}")

    private fun stateKey(type: HcType) = stringPreferencesKey("cursor_state_${type.name}")
}
