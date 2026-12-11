package io.healthassistant.android.data

import io.healthassistant.shared.sync.InMemoryOutboxStore
import io.healthassistant.shared.sync.MutationQueue
import io.healthassistant.shared.sync.SendResult
import io.healthassistant.shared.sync.SyncSender
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A create/edit form captures its patient when it opens. A later switch to
 * another connection must not redirect the queued write.
 */
class PatientWriteRoutingTest {
    private val offlineSender =
        object : SyncSender {
            override suspend fun send(
                method: String,
                path: String,
                body: ByteArray,
            ): SendResult = SendResult.Transient(503)
        }

    @Test
    fun `a create opened for A still lands on A after the active switches to B`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            val openedForA = FormConnection.resolve(targetConnectionId = null, activeConnectionId = "conn-a")

            // The active connection switches, but the open form keeps A.
            FormConnection.resolve(targetConnectionId = null, activeConnectionId = "conn-b")

            val queue =
                MutationQueue(
                    store,
                    offlineSender,
                    idGenerator = { "mutation-1" },
                    clock = { 1L },
                    connectionId = openedForA.connectionId,
                )
            queue.create("/medications") { ByteArray(0) }

            assertEquals("conn-a", store.get("mutation-1")!!.connectionId)
        }

    @Test
    fun `an explicit patient context wins over the active connection`() {
        val opened = FormConnection.resolve(targetConnectionId = "conn-a", activeConnectionId = "conn-b")

        assertEquals("conn-a", opened.connectionId)
    }
}
