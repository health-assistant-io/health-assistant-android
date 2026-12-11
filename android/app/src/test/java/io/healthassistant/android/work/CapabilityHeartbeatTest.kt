package io.healthassistant.android.work

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.test.core.app.ApplicationProvider
import io.healthassistant.android.data.MedicationReminderRepository
import io.healthassistant.android.data.PushDeviceStore
import io.healthassistant.shared.push.PushHandshake
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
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
 * W2-exit — the daily capability heartbeat: due after the 7-day window lapses,
 * idempotent for the stored target, and an upgraded install reports its real
 * (binding-derived) reminder toggle on the first start.
 */
@RunWith(RobolectricTestRunner::class)
class CapabilityHeartbeatTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private lateinit var store: DataStore<Preferences>

    private val day = 24L * 60 * 60 * 1000

    @Before
    fun setUp() {
        store =
            PreferenceDataStoreFactory.create(
                scope = scope,
                produceFile = { File(temp.root, "medications.preferences_pb") },
            )
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun `a binding untouched for eight days is due for a heartbeat`() {
        val now = System.currentTimeMillis()

        assertTrue(
            "the server's 7-day window must never lapse",
            CapabilityHeartbeatPolicy.isDue(now - 8 * day, now),
        )
        assertFalse("a recent beat is not repeated", CapabilityHeartbeatPolicy.isDue(now - 3_600_000L, now))
        assertTrue("an upgrade never reported a beat", CapabilityHeartbeatPolicy.isDue(null, now))
    }

    @Test
    fun `an upgraded install reports its real toggle on first start`() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            // No stored explicit toggle: the binding-derived default is on.
            val repo = MedicationReminderRepository(context, store, isBound = { true })

            assertTrue("local reminders default on for a bound patient", repo.currentPrefs().enabled)
            assertTrue("the first start is due", CapabilityHeartbeatPolicy.isDue(null, System.currentTimeMillis()))

            val body =
                PushHandshake
                    .registrationBody(
                        deviceId = "device-1",
                        platform = "unifiedpush",
                        endpointUrl = "https://push.example/abc",
                        appVersion = "1.3.0",
                        remindersEnabled = repo.currentPrefs().enabled,
                        timezone = "Europe/Athens",
                    ).decodeToString()

            assertTrue("upgrade reports the real value: $body", body.contains(""""reminders_enabled":true"""))
            assertTrue(body.contains(""""timezone":"Europe/Athens""""))
        }

    @Test
    fun `the stored device id is stable so the heartbeat upserts one target`() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val first = PushDeviceStore(context).deviceId()
            val second = PushDeviceStore(context).deviceId()

            assertEquals("a second target must never be created", first, second)
        }

    @Test
    fun `the last heartbeat is persisted and refreshed`() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val push = PushDeviceStore(context)
            push.markHeartbeat(1_000L)

            assertEquals(1_000L, push.lastHeartbeatMs())
            push.clear()
            assertEquals("clearing the endpoint also clears the beat", null, push.lastHeartbeatMs())
        }
}
