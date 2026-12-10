package io.healthassistant.android.data.cache

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.healthassistant.android.data.RoomDoseRowStore
import io.healthassistant.shared.doses.DoseSyncState
import io.healthassistant.shared.doses.LocalDoseRow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * W2.2.1 — the Room round-trip of the local dose mirror: every field survives,
 * the outbox id (`clientUuid`) is the primary key so a replay updates one row,
 * and the sync state + dead reason round-trip. A connection-scoped read never
 * sees another connection's rows.
 */
@RunWith(RobolectricTestRunner::class)
class DoseEventDaoTest {
    private lateinit var db: ObservationDatabase
    private lateinit var store: RoomDoseRowStore

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, ObservationDatabase::class.java).allowMainThreadQueries().build()
        store = RoomDoseRowStore(db.doseEventDao())
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun row(
        clientUuid: String = "client-1",
        connectionId: String = CONN,
        status: String = "snoozed",
        syncState: DoseSyncState = DoseSyncState.PENDING,
    ) = LocalDoseRow(
        clientUuid = clientUuid,
        connectionId = connectionId,
        medicationId = "med-1",
        scheduledAtMs = 1_765_357_200_000L,
        status = status,
        takenAtMs = null,
        skippedAtMs = null,
        snoozedUntilMs = 1_765_359_000_000L,
        actor = "user-1",
        source = "app",
        note = "with water",
        syncState = syncState,
        deadReason = null,
        createdAtMs = 1_765_357_300_000L,
        updatedAtMs = 1_765_357_300_000L,
    )

    @Test
    fun `every mirrored field round-trips`() =
        runTest {
            store.upsert(row())

            val stored = store.get(CONN, "client-1")!!
            assertEquals("med-1", stored.medicationId)
            assertEquals(1_765_357_200_000L, stored.scheduledAtMs)
            assertEquals("snoozed", stored.status)
            assertEquals(1_765_359_000_000L, stored.snoozedUntilMs)
            assertEquals("user-1", stored.actor)
            assertEquals("app", stored.source)
            assertEquals("with water", stored.note)
            assertEquals(DoseSyncState.PENDING, stored.syncState)
            assertNull(stored.takenAtMs)
        }

    @Test
    fun `the outbox id is the key so a replay updates one row`() =
        runTest {
            store.upsert(row(status = "taken"))
            store.upsert(row(status = "skipped"))

            assertEquals(1, db.doseEventDao().count(CONN))
            assertEquals("skipped", store.get(CONN, "client-1")!!.status)
        }

    @Test
    fun `a duplicate replay clears the pending state to synced`() =
        runTest {
            store.upsert(row())
            store.markSyncState(CONN, "client-1", DoseSyncState.SYNCED, null, 2_000L)

            val stored = store.get(CONN, "client-1")!!
            assertEquals(DoseSyncState.SYNCED, stored.syncState)
            assertNull(stored.deadReason)
            assertEquals(2_000L, stored.updatedAtMs)
            assertEquals(0, store.pending(CONN).size)
        }

    @Test
    fun `a rejected row keeps its visible reason`() =
        runTest {
            store.upsert(row())
            store.markSyncState(CONN, "client-1", DoseSyncState.DEAD_LETTER, "permanent (422): invalid", 3_000L)

            val stored = store.get(CONN, "client-1")!!
            assertEquals(DoseSyncState.DEAD_LETTER, stored.syncState)
            assertEquals("permanent (422): invalid", stored.deadReason)
        }

    @Test
    fun `rows are connection scoped`() =
        runTest {
            store.upsert(row(clientUuid = "c1", connectionId = CONN))
            store.upsert(row(clientUuid = "c2", connectionId = "other"))

            assertEquals(1, store.all(CONN).size)
            assertEquals(1, store.all("other").size)
            assertNull(store.get(CONN, "c2"))
            assertEquals(
                listOf("c1"),
                db
                    .doseEventDao()
                    .observe(CONN)
                    .first()
                    .map { it.clientUuid },
            )
        }

    private companion object {
        const val CONN = "conn-active"
    }
}
