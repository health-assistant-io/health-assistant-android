package io.healthassistant.shared.sync

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * W2.2 fix 5 — a process killed mid-send leaves claimed items IN_FLIGHT. The
 * drain reclaims an item whose claim lease expired back to PENDING, so it is not
 * stranded forever. Applies to every queued mutation, not just doses.
 */
class OutboxReclaimTest {
    private fun item(id: String = "m1") =
        OutboxItem(id = id, method = "POST", path = "/dose-events", createdAt = 0L)

    @Test
    fun `a claimed item is reclaimed only after its lease expires`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            store.enqueue(item())
            val claimedAt = 1_000L

            val claimed = store.claim(OutboxLane.DEFAULT, limit = 10, now = claimedAt)
            assertEquals(OutboxStatus.IN_FLIGHT, claimed.single().status)

            assertEquals(
                "a fresh claim is still leased",
                0,
                store.reclaimInFlight(claimedAt + OutboxStore.IN_FLIGHT_LEASE_MS - 1),
            )
            assertEquals(OutboxStatus.IN_FLIGHT, store.get("m1")!!.status)

            assertEquals(1, store.reclaimInFlight(claimedAt + OutboxStore.IN_FLIGHT_LEASE_MS))
            assertEquals(OutboxStatus.PENDING, store.get("m1")!!.status)
        }

    @Test
    fun `the coordinator drains a stranded item after the reclaim`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            store.enqueue(item("stranded"))
            val claimedAt = 1_000L
            store.claim(OutboxLane.DEFAULT, limit = 10, now = claimedAt)

            val sender = object : SyncSender {
                var sent = 0

                override suspend fun send(
                    method: String,
                    path: String,
                    body: ByteArray,
                ): SendResult {
                    sent++
                    return SendResult.Success()
                }
            }
            val after = claimedAt + OutboxStore.IN_FLIGHT_LEASE_MS
            val result = SyncCoordinator(store, sender).drain(now = after)

            assertTrue(result.synced == 1 || sender.sent == 1)
            assertNull("the stranded item was sent and removed", store.get("stranded"))
        }
}
