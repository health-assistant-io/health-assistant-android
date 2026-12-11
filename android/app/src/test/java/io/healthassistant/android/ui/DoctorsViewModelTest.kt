package io.healthassistant.android.ui

import io.healthassistant.bridge.BridgeClient
import io.healthassistant.shared.sync.InMemoryOutboxStore
import io.healthassistant.shared.sync.MutationQueue
import io.healthassistant.shared.sync.SendResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** W3.5.1 — doctor create is online-only (no server dedup key) and a doctor
 *  edit/delete goes through the outbox. */
@OptIn(ExperimentalCoroutinesApi::class)
class DoctorsViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun vm(
        queue: MutationQueue,
        client: BridgeClient = BridgeClient("http://127.0.0.1:1", "test"),
    ) = DoctorsViewModel(client, queue)

    @Test
    fun `a doctor create is sent once and never queued for a retry`() =
        runTest(dispatcher) {
            val store = InMemoryOutboxStore()
            val sender = RecordingSender(SendResult.Success())
            val vm = vm(MutationQueue(store, sender, idGenerator = { "d1" }, clock = { 7L }))
            advanceUntilIdle()

            vm.add("Dr A", "cardiology", null, null)
            advanceUntilIdle()

            assertEquals("POST", sender.calls.single().first)
            assertEquals("/doctors", sender.calls.single().second)
            assertNull("a non-idempotent create is never persisted", store.get("d1"))
        }

    @Test
    fun `an offline doctor create surfaces needs connection and queues nothing`() =
        runTest(dispatcher) {
            val store = InMemoryOutboxStore()
            val sender = RecordingSender(SendResult.Transient(503))
            val vm = vm(MutationQueue(store, sender, idGenerator = { "d1" }, clock = { 7L }))
            advanceUntilIdle()

            vm.add("Dr A", null, null, null)
            advanceUntilIdle()

            assertEquals(MutationIssue.NEEDS_CONNECTION, vm.state.value.mutationIssue)
            assertTrue(store.snapshot().isEmpty())
        }

    @Test
    fun `a doctor delete is queued`() =
        runTest(dispatcher) {
            val store = InMemoryOutboxStore()
            val vm = vm(MutationQueue(store, RecordingSender(SendResult.Transient(503)), idGenerator = { "dd" }, clock = { 7L }))
            advanceUntilIdle()

            vm.delete("doctor-1")
            advanceUntilIdle()

            assertEquals("DELETE", store.get("dd")!!.method)
            assertEquals("/doctors/doctor-1", store.get("dd")!!.path)
        }
}
