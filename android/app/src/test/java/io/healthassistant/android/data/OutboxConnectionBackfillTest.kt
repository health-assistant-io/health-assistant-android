package io.healthassistant.android.data

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.healthassistant.android.data.cache.ObservationDatabase
import io.healthassistant.bridge.BridgeClient
import io.healthassistant.shared.sync.OutboxItem
import io.healthassistant.shared.sync.SendResult
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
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
 * Legacy outbox rows written before the patient column existed are stamped
 * exactly once. A later launch with a changed saved-connection set must never
 * retarget a row, and a multi-patient first launch leaves it dead-lettered.
 */
@RunWith(RobolectricTestRunner::class)
class OutboxConnectionBackfillTest {
    @get:Rule
    val tmpFolder: TemporaryFolder = TemporaryFolder.builder().assureDeletion().build()

    private lateinit var context: Context
    private lateinit var db: ObservationDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, ObservationDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun dataStore() = PreferenceDataStoreFactory.create(produceFile = { File(tmpFolder.newFolder(), "backfill.preferences_pb") })

    private fun legacy(id: String) =
        OutboxItem(
            id = id,
            method = "POST",
            path = "/medications",
            connectionId = null,
            createdAt = 1L,
        )

    @Test
    fun `the stamp runs once and a later changed connection set cannot retarget`() =
        runTest {
            val store = RoomOutboxStore(db)
            val dataStore = dataStore()
            store.enqueue(legacy("a"))

            val first = OutboxConnectionBackfill.runOnce(context, { db.outboxDao() }, { listOf("conn-a") }, dataStore)

            assertEquals(1, first)
            assertEquals("conn-a", store.get("a")!!.connectionId)

            val second = OutboxConnectionBackfill.runOnce(context, { db.outboxDao() }, { listOf("conn-b") }, dataStore)

            assertEquals("a second launch must not stamp again", 0, second)
            assertEquals("conn-a", store.get("a")!!.connectionId)
        }

    @Test
    fun `several connections on the first launch leave the row unscoped for good`() =
        runTest {
            val store = RoomOutboxStore(db)
            val dataStore = dataStore()
            store.enqueue(legacy("a"))

            val first = OutboxConnectionBackfill.runOnce(context, { db.outboxDao() }, { listOf("conn-a", "conn-b") }, dataStore)
            val later = OutboxConnectionBackfill.runOnce(context, { db.outboxDao() }, { listOf("conn-a") }, dataStore)

            assertEquals(0, first)
            assertEquals(0, later)
            val row = store.get("a")!!
            assertNull(row.connectionId)
            val sender =
                ConnectionScopedSender(
                    loadCredentials = { emptyList() },
                    activeClient = BridgeClient("http://localhost", "conn-a"),
                    activeConnectionId = "conn-a",
                )
            val result = sender.senderFor(row).send("POST", "/medications", ByteArray(0))
            assertTrue(result is SendResult.Permanent)
            assertEquals("connection_unknown", (result as SendResult.Permanent).message)
        }

    @Test
    fun `no saved connection leaves the row untouched and sets the flag`() =
        runTest {
            val store = RoomOutboxStore(db)
            val dataStore = dataStore()
            store.enqueue(legacy("a"))

            val first = OutboxConnectionBackfill.runOnce(context, { db.outboxDao() }, { emptyList() }, dataStore)
            val later = OutboxConnectionBackfill.runOnce(context, { db.outboxDao() }, { listOf("conn-later") }, dataStore)

            assertEquals(0, first)
            assertEquals("the one-shot already ran, so a later connection cannot adopt the row", 0, later)
            assertNull(store.get("a")!!.connectionId)
        }
}
