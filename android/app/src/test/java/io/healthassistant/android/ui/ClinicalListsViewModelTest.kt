package io.healthassistant.android.ui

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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** W3.5.1 — vaccines and clinical events are createable through the outbox. */
@OptIn(ExperimentalCoroutinesApi::class)
class ClinicalListsViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `a vaccine create is queued with the lowercase completed status`() =
        runTest(dispatcher) {
            val store = InMemoryOutboxStore()
            val queue = MutationQueue(store, RecordingSender(SendResult.Transient(503)), idGenerator = { "v1" }, clock = { 7L })
            val repo = testClinicalRecordRepository(FakeClinicalRecordCache(), FakeClinicalRecordGateway(), online = false)
            val vm = VaccinesViewModel(queue, repo)
            advanceUntilIdle()

            vm.create("Flu", "2026-11-01")
            advanceUntilIdle()

            val item = store.get("v1")!!
            assertEquals("POST", item.method)
            assertEquals("/vaccines", item.path)
            val body = item.payload.decodeToString()
            assertTrue("the server enum is lowercase: $body", body.contains("\"status\":\"completed\""))
        }

    @Test
    fun `a clinical-event create is queued with the uppercase active status`() =
        runTest(dispatcher) {
            val store = InMemoryOutboxStore()
            val queue = MutationQueue(store, RecordingSender(SendResult.Transient(503)), idGenerator = { "c1" }, clock = { 7L })
            val repo = testClinicalRecordRepository(FakeClinicalRecordCache(), FakeClinicalRecordGateway(), online = false)
            val vm = ClinicalEventsViewModel(queue, repo)
            advanceUntilIdle()

            vm.create("flare")
            advanceUntilIdle()

            val item = store.get("c1")!!
            assertEquals("POST", item.method)
            assertEquals("/clinical-events", item.path)
            val body = item.payload.decodeToString()
            assertTrue("ClinicalEventStatus is uppercase: $body", body.contains("\"status\":\"ACTIVE\""))
        }
}
