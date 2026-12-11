package io.healthassistant.android.data.cache

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.healthassistant.android.data.RoomOutboxStore
import io.healthassistant.shared.sync.OutboxItem
import io.healthassistant.shared.sync.OutboxLane
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Two drains racing the same outbox must never claim one row twice. */
@RunWith(RobolectricTestRunner::class)
class OutboxClaimConcurrencyTest {
    private lateinit var db: ObservationDatabase
    private lateinit var store: RoomOutboxStore

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, ObservationDatabase::class.java).allowMainThreadQueries().build()
        store = RoomOutboxStore(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `pending previews never load another patient's rows`() =
        runTest {
            store.enqueue(OutboxItem(id = "a", method = "POST", path = "/documents", connectionId = "conn-a", createdAt = 1L))
            store.enqueue(OutboxItem(id = "b", method = "POST", path = "/documents", connectionId = "conn-b", createdAt = 2L))

            val forB = store.pendingPreviews("/documents", limit = 10, connectionId = "conn-b")

            assertEquals(listOf("b"), forB.map { it.id })
        }

    @Test
    fun `concurrent claims win each row exactly once`() =
        runTest {
            (1..20).forEach { id ->
                store.enqueue(OutboxItem(id = "m$id", method = "POST", path = "/documents", createdAt = id.toLong()))
            }

            val first = async(Dispatchers.Default) { store.claim(OutboxLane.DEFAULT, limit = 20, now = 1_000L) }
            val second = async(Dispatchers.Default) { store.claim(OutboxLane.DEFAULT, limit = 20, now = 1_000L) }
            val claimed = first.await() + second.await()

            assertEquals("every row is claimed once", 20, claimed.size)
            assertEquals("no row is claimed twice", 20, claimed.map { it.id }.toSet().size)
            assertEquals(0, store.pendingCount(OutboxLane.DEFAULT))
        }
}
