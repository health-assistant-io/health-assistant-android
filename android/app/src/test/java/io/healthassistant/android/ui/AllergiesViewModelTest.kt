package io.healthassistant.android.ui

import io.healthassistant.shared.sync.InMemoryOutboxStore
import io.healthassistant.shared.sync.MutationQueue
import io.healthassistant.shared.sync.OutboxStatus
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

/**
 * BUG-012 — allergy mutations go through the durable outbox: an offline create
 * is queued with its client UUID in the body, the row renders as pending, and a
 * delete either lands or tells the user it needs a connection.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AllergiesViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `offline create is queued with the client id and normalized criticality`() =
        runTest(dispatcher) {
            val store = InMemoryOutboxStore()
            val sender = RecordingSender(SendResult.Transient(503))
            val queue = MutationQueue(store, sender, idGenerator = { "allergy-1" }, clock = { 7L })
            val cache = FakeClinicalRecordCache()
            val repo = testClinicalRecordRepository(cache, FakeClinicalRecordGateway(), online = false)
            var drains = 0
            val vm = AllergiesViewModel(queue, repo, drainAfterQueue = { drains++ })
            advanceUntilIdle()

            vm.add("  Penicillin ", "high")
            advanceUntilIdle()

            val item = store.get("allergy-1")!!
            assertEquals("POST", item.method)
            assertEquals("/allergies", item.path)
            assertEquals(OutboxStatus.PENDING, item.status)
            val body = item.payload.decodeToString()
            assertTrue("the client UUID must be the server idempotency key: $body", body.contains("\"id\":\"allergy-1\""))
            assertTrue("the form name must be in the body: $body", body.contains("\"text\":\"Penicillin\""))
            assertTrue("criticality is normalized: $body", body.contains("\"criticality\":\"HIGH\""))
            assertEquals(0, sender.calls.size)
            assertEquals(1, drains)
            assertEquals(
                listOf("allergy-1"),
                vm.state.value.pending
                    .map { it.id },
            )
            assertNull(vm.state.value.mutationIssue)
        }

    @Test
    fun `a new ViewModel instance seeds the pending row from the store`() =
        runTest(dispatcher) {
            val store = InMemoryOutboxStore()
            store.enqueue(
                io.healthassistant.shared.sync.OutboxItem(
                    id = "allergy-1",
                    method = "POST",
                    path = "/allergies",
                    createdAt = 7L,
                ),
            )
            val queue = MutationQueue(store, RecordingSender(SendResult.Transient(503)), idGenerator = { "unused" }, clock = { 7L })
            val cache = FakeClinicalRecordCache()
            val repo = testClinicalRecordRepository(cache, FakeClinicalRecordGateway(), online = false)

            val restarted = AllergiesViewModel(queue, repo)
            advanceUntilIdle()

            assertEquals(
                "the outbox still holds the create after a restart",
                listOf("allergy-1"),
                restarted.state.value.pending
                    .map { it.id },
            )
        }

    @Test
    fun `delete queues the DELETE and purges the cached row immediately`() =
        runTest(dispatcher) {
            val store = InMemoryOutboxStore()
            val cache = FakeClinicalRecordCache()
            cache.storeAllergies(listOf(allergyRow("a1", "Peanuts")))
            val gateway = FakeClinicalRecordGateway(allergies = listOf(allergyModel("a1", "Peanuts")))
            val sender = RecordingSender(SendResult.Transient(503))
            val queue = MutationQueue(store, sender, idGenerator = { "del-1" }, clock = { 7L })
            val repo = testClinicalRecordRepository(cache, gateway, online = false)
            val vm = AllergiesViewModel(queue, repo)
            advanceUntilIdle()

            vm.delete("a1")
            advanceUntilIdle()

            val item = store.get("del-1")!!
            assertEquals("DELETE", item.method)
            assertEquals("/allergies/a1", item.path)
            assertNull(
                "the cached row is purged before the drain",
                vm.state.value.allergies
                    .firstOrNull { it.id == "a1" },
            )
        }

    @Test
    fun `edit goes through the outbox as a PUT`() =
        runTest(dispatcher) {
            val store = InMemoryOutboxStore()
            val sender = RecordingSender(SendResult.Success())
            val queue = MutationQueue(store, sender, idGenerator = { "edit-1" }, clock = { 7L })
            val repo = testClinicalRecordRepository(FakeClinicalRecordCache(), FakeClinicalRecordGateway(), online = true)
            val vm = AllergiesViewModel(queue, repo)
            advanceUntilIdle()

            vm.edit("a1", "Latex", "high", "RESOLVED")
            advanceUntilIdle()

            val call = sender.calls.single()
            assertEquals("PUT", call.first)
            assertEquals("/allergies/a1", call.second)
            val body = call.third.decodeToString()
            assertTrue(body.contains("\"clinical_status\":\"RESOLVED\""))
            assertTrue(body.contains("\"criticality\":\"HIGH\""))
        }
}
