package io.healthassistant.android.ui

import io.healthassistant.shared.data.cache.ClinicalRecordCacheMapper
import io.healthassistant.shared.reminders.DoseTime
import io.healthassistant.shared.sync.InMemoryOutboxStore
import io.healthassistant.shared.sync.MutationQueue
import io.healthassistant.shared.sync.OutboxStatus
import io.healthassistant.shared.sync.SendResult
import io.healthassistant.shared.sync.SyncCoordinator
import io.healthassistant.shared.time.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.TimeZone
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.time.Instant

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

    @Test
    fun `offline schedule edit is queued as a PUT and shown pending`() =
        runTest(dispatcher) {
            val store = InMemoryOutboxStore()
            val sender = RecordingSender(SendResult.Transient(503))
            val queue = MutationQueue(store, sender, idGenerator = { "edit-1" }, clock = { 7L })
            val cache = FakeClinicalRecordCache()
            cache.storeMedications(listOf(medicationRow("m1", "Vitamin D", """{"repeat":{"timeOfDay":["09:00"]}}""")))
            val gateway =
                FakeClinicalRecordGateway(
                    medications = listOf(medicationModel("m1", "Vitamin D")),
                )
            val repo = testClinicalRecordRepository(cache, gateway, online = false)
            var reschedules = 0
            val vm = MedicationsViewModel(queue, repo, reschedule = { reschedules++ })
            advanceUntilIdle()

            vm.editSchedule("m1", listOf(DoseTime(8, 0), DoseTime(20, 0)), setOf(1, 3), false)
            advanceUntilIdle()

            val item = store.get("edit-1")!!
            assertEquals("PUT", item.method)
            assertEquals("/medications/m1", item.path)
            val body = item.payload.decodeToString()
            assertTrue("the FHIR times must be in the body: $body", body.contains("\"time_of_day\":[\"08:00\",\"20:00\"]"))
            assertTrue("the weekdays must be in the body: $body", body.contains("\"days_of_week\":[\"mon\",\"wed\"]"))
            assertTrue("only the frequency block is sent: $body", body.startsWith("{\"frequency\":"))
            assertEquals(
                "the edit is attempted once inline and then durably queued on the transient failure",
                1,
                sender.calls.size,
            )
            assertTrue(
                "the row shows the edit as pending until it drains",
                vm.state.value.pendingSchedules
                    .contains("m1"),
            )
            assertEquals("no reschedule until the edit lands", 0, reschedules)
        }

    @Test
    fun `a drained schedule edit clears the pending state and reschedules`() =
        runTest(dispatcher) {
            val store = InMemoryOutboxStore()
            val sender = RecordingSender(SendResult.Transient(503))
            val queue = MutationQueue(store, sender, idGenerator = { "edit-1" }, clock = { 7L })
            val cache = FakeClinicalRecordCache()
            cache.storeMedications(listOf(medicationRow("m1", "Vitamin D")))
            val repo = testClinicalRecordRepository(cache, FakeClinicalRecordGateway(), online = true)
            var reschedules = 0
            val drain = {
                sender.result = SendResult.Success()
                runBlocking { SyncCoordinator(store, sender).drain(now = 1_000L) }
                Unit
            }
            val vm = MedicationsViewModel(queue, repo, drainAfterQueue = drain, reschedule = { reschedules++ })
            advanceUntilIdle()

            vm.editSchedule("m1", listOf(DoseTime(8, 0)), emptySet(), false)
            advanceUntilIdle()

            assertEquals("the inline attempt plus the drain", 2, sender.calls.size)
            assertEquals("PUT", sender.calls.last().first)
            assertNull("the outbox row is gone after a clean send", store.get("edit-1"))
            assertTrue(
                "the pending row is cleared once it drains",
                vm.state.value.pendingSchedules
                    .isEmpty(),
            )
            assertEquals("the reminder schedule is re-armed after the edit lands", 1, reschedules)
            assertNull(vm.state.value.mutationIssue)
        }

    @Test
    fun `a rejected schedule edit surfaces the reason and clears pending`() =
        runTest(dispatcher) {
            val store = InMemoryOutboxStore()
            val sender = RecordingSender(SendResult.Transient(503))
            val queue = MutationQueue(store, sender, idGenerator = { "edit-1" }, clock = { 7L })
            val cache = FakeClinicalRecordCache()
            cache.storeMedications(listOf(medicationRow("m1", "Vitamin D")))
            val repo = testClinicalRecordRepository(cache, FakeClinicalRecordGateway(), online = true)
            val drain = {
                sender.result = SendResult.Permanent(422, "invalid timing")
                runBlocking { SyncCoordinator(store, sender).drain(now = 1_000L) }
                Unit
            }
            val vm = MedicationsViewModel(queue, repo, drainAfterQueue = drain)
            advanceUntilIdle()

            vm.editSchedule("m1", listOf(DoseTime(8, 0)), emptySet(), false)
            advanceUntilIdle()

            assertEquals(
                "a dead-lettered edit is visible, never dropped",
                MutationIssue.REJECTED,
                vm.state.value.mutationIssue,
            )
            assertTrue(
                vm.state.value.pendingSchedules
                    .isEmpty(),
            )
        }

    @Test
    fun `a schedule conflict is surfaced without overwriting the server`() =
        runTest(dispatcher) {
            val store = InMemoryOutboxStore()
            val sender = RecordingSender(SendResult.Permanent(409, "conflict"))
            val queue = MutationQueue(store, sender, idGenerator = { "edit-1" }, clock = { 7L })
            val cache = FakeClinicalRecordCache()
            cache.storeMedications(listOf(medicationRow("m1", "Vitamin D")))
            val repo = testClinicalRecordRepository(cache, FakeClinicalRecordGateway(), online = true)
            val vm = MedicationsViewModel(queue, repo)
            advanceUntilIdle()

            vm.editSchedule("m1", listOf(DoseTime(8, 0)), emptySet(), false)
            advanceUntilIdle()

            assertEquals(MutationIssue.CONFLICT, vm.state.value.mutationIssue)
            assertNull("a conflicting edit is not persisted", store.get("edit-1"))
            assertTrue(
                vm.state.value.pendingSchedules
                    .isEmpty(),
            )
        }

    @Test
    fun `an edit that only changes the time keeps the record interval in the PUT body`() =
        runTest(dispatcher) {
            val store = InMemoryOutboxStore()
            val sender = RecordingSender(SendResult.Transient(503))
            val queue = MutationQueue(store, sender, idGenerator = { "edit-1" }, clock = { 7L })
            val cache = FakeClinicalRecordCache()
            cache.storeMedications(
                listOf(
                    medicationRow("m1", "Vitamin D", """{"repeat":{"frequency":1,"period":2,"periodUnit":"d","timeOfDay":["09:00"]}}"""),
                ),
            )
            val repo = testClinicalRecordRepository(cache, FakeClinicalRecordGateway(), online = false)
            val vm = MedicationsViewModel(queue, repo)
            advanceUntilIdle()

            vm.editSchedule("m1", listOf(DoseTime(10, 0)), emptySet(), false)
            advanceUntilIdle()

            val body = store.get("edit-1")!!.payload.decodeToString()
            assertTrue("the every-2-days cadence must survive a time edit: $body", body.contains("\"period\":2"))
            assertTrue("the count stays one dose per period: $body", body.contains("\"frequency\":1"))
            assertTrue("the new time is the only change: $body", body.contains("\"time_of_day\":[\"10:00\"]"))
        }

    @Test
    fun `the next dose is derived from the record frequency`() =
        runTest(dispatcher) {
            val store = InMemoryOutboxStore()
            val queue = MutationQueue(store, RecordingSender(SendResult.Success()), idGenerator = { "unused" }, clock = { 7L })
            val cache = FakeClinicalRecordCache()
            cache.storeMedications(
                listOf(
                    medicationRow("m1", "Metformin", """{"repeat":{"timeOfDay":["09:00","21:00"]}}"""),
                    medicationRow("m2", "Ibuprofen PRN", """{"repeat":{"asNeeded":true,"timeOfDay":["09:00"]}}"""),
                ),
            )
            val repo = testClinicalRecordRepository(cache, FakeClinicalRecordGateway(), online = false)
            val vm = MedicationsViewModel(queue, repo, zone = TimeZone.of("Europe/Athens"))
            advanceUntilIdle()

            val next = vm.state.value.nextDoses["m1"]!!
            assertTrue(
                "the next dose is one of the record's times: ${next.dose}",
                next.dose in listOf(DoseTime(9, 0), DoseTime(21, 0)),
            )
            assertTrue(next.time > Instant.fromEpochMilliseconds(SystemClock.nowMs()))
            assertNull(
                "an as-needed medication never has a next dose",
                vm.state.value.nextDoses["m2"],
            )
        }
}
