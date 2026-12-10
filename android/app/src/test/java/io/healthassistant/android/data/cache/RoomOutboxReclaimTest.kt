package io.healthassistant.android.data.cache

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.healthassistant.android.data.RoomOutboxStore
import io.healthassistant.shared.sync.OutboxItem
import io.healthassistant.shared.sync.OutboxLane
import io.healthassistant.shared.sync.OutboxStatus
import io.healthassistant.shared.sync.OutboxStore
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * W2.2 fix 5 — the Room outbox writes a claim lease when it flips an item to
 * IN_FLIGHT and reclaims it once the lease expires, so a process death mid-send
 * does not strand the mutation forever.
 */
@RunWith(RobolectricTestRunner::class)
class RoomOutboxReclaimTest {
    private lateinit var db: ObservationDatabase
    private lateinit var store: RoomOutboxStore

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, ObservationDatabase::class.java).allowMainThreadQueries().build()
        store = RoomOutboxStore(db.outboxDao())
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `reclaim returns a stranded in-flight item to pending after the lease`() =
        runTest {
            store.enqueue(OutboxItem(id = "m1", method = "POST", path = "/dose-events", createdAt = 0L))
            val claimedAt = 1_000L

            val claimed = store.claim(OutboxLane.DEFAULT, limit = 10, now = claimedAt)
            assertEquals(OutboxStatus.IN_FLIGHT, claimed.single().status)

            assertEquals(0, store.reclaimInFlight(claimedAt + OutboxStore.IN_FLIGHT_LEASE_MS - 1))
            assertEquals(OutboxStatus.IN_FLIGHT, store.get("m1")!!.status)

            assertEquals(1, store.reclaimInFlight(claimedAt + OutboxStore.IN_FLIGHT_LEASE_MS))
            assertEquals(OutboxStatus.PENDING, store.get("m1")!!.status)
        }
}
