package io.healthassistant.android.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.healthassistant.android.data.cache.ObservationDatabase
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * W2.2.4 fix — editing only the threshold must not re-anchor the count or clear
 * the "already reminded" marker; only a changed count re-anchors.
 */
@RunWith(RobolectricTestRunner::class)
class RoomSupplyStoreTest {
    private lateinit var db: ObservationDatabase
    private var now = 1_000L
    private lateinit var store: RoomSupplyStore

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, ObservationDatabase::class.java).allowMainThreadQueries().build()
        store = RoomSupplyStore(db.supplyDao(), CONN, clock = { now })
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `editing only the threshold keeps the count anchor and reminder marker`() =
        runTest {
            store.save("med-1", count = 20, lowThreshold = 3)
            now = 5_000L
            store.markNotified("med-1")
            now = 6_000L
            store.save("med-1", count = 20, lowThreshold = 5)

            val stored = store.get("med-1")!!
            assertEquals(20, stored.count)
            assertEquals(5, stored.lowThreshold)
            assertEquals("a threshold-only edit must not re-anchor", 1_000L, stored.countedAtMs)
            assertEquals("a threshold-only edit must not clear the reminder marker", 5_000L, stored.notifiedAtMs)
        }

    @Test
    fun `changing the count re-anchors and clears the reminder marker`() =
        runTest {
            store.save("med-1", count = 20, lowThreshold = 5)
            now = 5_000L
            store.markNotified("med-1")
            now = 6_000L
            store.save("med-1", count = 18, lowThreshold = 5)

            val stored = store.get("med-1")!!
            assertEquals(18, stored.count)
            assertEquals(6_000L, stored.countedAtMs)
            assertNull("a new count is a new crossing", stored.notifiedAtMs)
        }

    private companion object {
        const val CONN = "conn-1"
    }
}
