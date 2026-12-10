package io.healthassistant.android.ui

import io.healthassistant.shared.data.cache.ClinicalRecordCacheMapper
import io.healthassistant.shared.sync.InMemoryOutboxStore
import io.healthassistant.shared.sync.MutationQueue
import io.healthassistant.shared.sync.OutboxStatus
import io.healthassistant.shared.sync.SendResult
import io.healthassistant.shared.sync.SyncCoordinator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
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

/**
 * BUG-012 — medication mutations go through the durable outbox: an offline
 * create is queued with its client UUID in the body (the server's idempotency
 * key), the row renders as pending, a drain flips it to the server row, and a
 * delete either lands or surfaces the reason instead of silently failing.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MedicationsViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `offline create is queued with the client id in the body and shown pending`() =
        runTest(dispatcher) {
            val store = InMemoryOutboxStore()
            val sender = RecordingSender(SendResult.Transient(503))
            val queue = MutationQueue(store, sender, idGenerator = { "client-1" }, clock = { 7L })
            val cache = FakeClinicalRecordCache()
            val repo = testClinicalRecordRepository(cache, FakeClinicalRecordGateway(), online = false)
            var drains = 0
            val vm = MedicationsViewModel(queue, repo, drainAfterQueue = { drains++ })
            advanceUntilIdle()

            vm.add("  Aspirin  ", " 100 mg ")
            advanceUntilIdle()

            val item = store.get("client-1")!!
            assertEquals("POST", item.method)
            assertEquals("/medications", item.path)
            assertEquals(OutboxStatus.PENDING, item.status)
            val body = item.payload.decodeToString()
            assertTrue("the client UUID must be the server idempotency key: $body", body.contains("\"id\":\"client-1\""))
            assertTrue("the form name must be in the body: $body", body.contains("\"text\":\"Aspirin\""))
            assertEquals("a queued create must not hit the network inline", 0, sender.calls.size)
            assertEquals("queueing must wake the drain", 1, drains)
            assertEquals(
                listOf("client-1"),
                vm.state.value.pending
                    .map { it.id },
            )
            assertEquals(
                "Aspirin",
                vm.state.value.pending
                    .single()
                    .name,
            )
            assertNull(vm.state.value.mutationIssue)
        }

    @Test
    fun `a new ViewModel instance seeds the pending row from the store`() =
        runTest(dispatcher) {
            val store = InMemoryOutboxStore()
            store.enqueue(
                io.healthassistant.shared.sync.OutboxItem(
                    id = "client-1",
                    method = "POST",
                    path = "/medications",
                    createdAt = 7L,
                ),
            )
            val queue = MutationQueue(store, RecordingSender(SendResult.Transient(503)), idGenerator = { "unused" }, clock = { 7L })
            val cache = FakeClinicalRecordCache()
            val repo = testClinicalRecordRepository(cache, FakeClinicalRecordGateway(), online = false)

            val restarted = MedicationsViewModel(queue, repo)
            advanceUntilIdle()

            assertEquals(
                "the outbox still holds the create after a restart",
                listOf("client-1"),
                restarted.state.value.pending
                    .map { it.id },
            )
        }

    @Test
    fun `a drained create replaces the pending row with the server row`() =
        runTest(dispatcher) {
            val store = InMemoryOutboxStore()
            val sender = RecordingSender(SendResult.Success())
            val queue = MutationQueue(store, sender, idGenerator = { "client-1" }, clock = { 7L })
            val cache = FakeClinicalRecordCache()
            val gateway = FakeClinicalRecordGateway()
            val repo = testClinicalRecordRepository(cache, gateway, online = true)
            val drain = {
                runBlocking { SyncCoordinator(store, sender).drain(now = 1_000L) }
                gateway.medications = listOf(ClinicalRecordCacheMapper.toModel(medicationRow("server-1", "Aspirin")))
            }
            val vm = MedicationsViewModel(queue, repo, drainAfterQueue = drain)
            advanceUntilIdle()

            vm.add("Aspirin", "100 mg")
            advanceUntilIdle()

            assertEquals("the create drains exactly once", 1, sender.calls.size)
            assertEquals("POST", sender.calls.single().first)
            assertNull("the outbox row is gone after a clean send", store.get("client-1"))
            assertTrue(
                "the pending row is replaced by the server row",
                vm.state.value.pending
                    .isEmpty(),
            )
            assertEquals(
                listOf("server-1"),
                vm.state.value.medications
                    .map { it.id },
            )
        }

    @Test
    fun `online delete goes through the queue and drops the cached row`() =
        runTest(dispatcher) {
            val store = InMemoryOutboxStore()
            val cache = FakeClinicalRecordCache()
            cache.storeMedications(listOf(medicationRow("m1", "Vitamin D")))
            val gateway = FakeClinicalRecordGateway(medications = listOf(medicationModel("m1", "Vitamin D")))
            val sender = RecordingSender(SendResult.Success(), onSend = { gateway.medications = emptyList() })
            val queue = MutationQueue(store, sender, idGenerator = { "del-1" }, clock = { 7L })
            val repo = testClinicalRecordRepository(cache, gateway, online = true)
            val vm = MedicationsViewModel(queue, repo)
            advanceUntilIdle()

            vm.delete("m1")
            advanceUntilIdle()

            assertEquals("DELETE", sender.calls.single().first)
            assertEquals("/medications/m1", sender.calls.single().second)
            assertTrue(
                vm.state.value.medications
                    .isEmpty(),
            )
            assertNull(vm.state.value.mutationIssue)
        }

    @Test
    fun `delete without a connection surfaces the reason and keeps the row`() =
        runTest(dispatcher) {
            val store = InMemoryOutboxStore()
            val sender = RecordingSender(SendResult.Transient(503))
            val queue = MutationQueue(store, sender, idGenerator = { "del-1" }, clock = { 7L })
            val cache = FakeClinicalRecordCache()
            cache.storeMedications(listOf(medicationRow("m1", "Vitamin D")))
            val gateway = FakeClinicalRecordGateway(medications = listOf(medicationModel("m1", "Vitamin D")))
            val repo = testClinicalRecordRepository(cache, gateway, online = false)
            val vm = MedicationsViewModel(queue, repo)
            advanceUntilIdle()

            vm.delete("m1")
            advanceUntilIdle()

            assertEquals(MutationIssue.NEEDS_CONNECTION, vm.state.value.mutationIssue)
            assertEquals(
                "a failed delete must not drop the row",
                listOf("m1"),
                vm.state.value.medications
                    .map { it.id },
            )
            assertNull("an online-only delete is not persisted", store.get("del-1"))
        }

    @Test
    fun `a server conflict is surfaced and the row is kept`() =
        runTest(dispatcher) {
            val store = InMemoryOutboxStore()
            val sender = RecordingSender(SendResult.Permanent(409, "conflict"))
            val queue = MutationQueue(store, sender, idGenerator = { "del-1" }, clock = { 7L })
            val cache = FakeClinicalRecordCache()
            cache.storeMedications(listOf(medicationRow("m1", "Vitamin D")))
            val gateway = FakeClinicalRecordGateway(medications = listOf(medicationModel("m1", "Vitamin D")))
            val repo = testClinicalRecordRepository(cache, gateway, online = true)
            val vm = MedicationsViewModel(queue, repo)
            advanceUntilIdle()

            vm.delete("m1")
            advanceUntilIdle()

            assertEquals(MutationIssue.CONFLICT, vm.state.value.mutationIssue)
            assertEquals(
                listOf("m1"),
                vm.state.value.medications
                    .map { it.id },
            )
        }
}
