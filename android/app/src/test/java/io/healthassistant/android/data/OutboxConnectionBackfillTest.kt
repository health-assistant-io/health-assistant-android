package io.healthassistant.android.data

import android.content.Context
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
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Legacy outbox rows written before the patient column existed stay unscoped
 * unless the device has exactly one connection; a multi-patient device keeps
 * the explicit `connection_unknown` dead-letter rather than guessing.
 */
@RunWith(RobolectricTestRunner::class)
class OutboxConnectionBackfillTest {
    private lateinit var db: ObservationDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, ObservationDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun legacy(id: String) =
        OutboxItem(
            id = id,
            method = "POST",
            path = "/medications",
            connectionId = null,
            createdAt = 1L,
        )

    @Test
    fun `one saved connection backfills every legacy row`() =
        runTest {
            val store = RoomOutboxStore(db)
            store.enqueue(legacy("a"))
            store.enqueue(legacy("b"))

            val changed = OutboxConnectionBackfill.backfill(db.outboxDao(), listOf("conn-only"))

            assertEquals(2, changed)
            assertEquals("conn-only", store.get("a")!!.connectionId)
            assertEquals("conn-only", store.get("b")!!.connectionId)
        }

    @Test
    fun `several saved connections keep legacy rows unscoped and dead-lettered`() =
        runTest {
            val store = RoomOutboxStore(db)
            store.enqueue(legacy("a"))

            val changed = OutboxConnectionBackfill.backfill(db.outboxDao(), listOf("conn-a", "conn-b"))

            assertEquals(0, changed)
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
    fun `no saved connection leaves the row untouched`() =
        runTest {
            val store = RoomOutboxStore(db)
            store.enqueue(legacy("a"))

            val changed = OutboxConnectionBackfill.backfill(db.outboxDao(), emptyList())

            assertEquals(0, changed)
            assertNull(store.get("a")!!.connectionId)
        }
}
