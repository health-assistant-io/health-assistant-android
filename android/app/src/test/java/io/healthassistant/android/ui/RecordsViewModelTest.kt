package io.healthassistant.android.ui

import io.healthassistant.bridge.BridgeClient
import io.healthassistant.bridge.SyncPayload
import io.healthassistant.shared.data.ExaminationSummary
import io.healthassistant.shared.data.cache.CacheRefreshMeta
import io.healthassistant.shared.data.cache.ExaminationCache
import io.healthassistant.shared.data.cache.ExaminationDeltaRow
import io.healthassistant.shared.data.repository.ConnectivityProvider
import io.healthassistant.shared.data.repository.ExaminationGateway
import io.healthassistant.shared.data.repository.ExaminationRepository
import io.healthassistant.shared.healthconnect.HcType
import io.healthassistant.shared.sync.InMemoryOutboxStore
import io.healthassistant.shared.sync.MutationQueue
import io.healthassistant.shared.sync.OutboxItem
import io.healthassistant.shared.sync.OutboxStatus
import io.healthassistant.shared.sync.SendResult
import io.healthassistant.shared.sync.SyncCoordinator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * BUG-012 — examination creates go through the durable outbox: an offline create
 * is queued with its client UUID in the body (the server's idempotency key), a
 * new ViewModel instance seeds the pending row from the store after a restart,
 * and a drain removes it. Also guards against a direct `POST /examinations`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RecordsViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun vm(
        queue: MutationQueue,
        repo: ExaminationRepository,
        probe: Boolean = false,
        drains: () -> Unit = {},
    ) = RecordsViewModel(
        queue = queue,
        client = BridgeClient("http://localhost", "test-integration"),
        examRepo = repo,
        loadFailedMsg = "load failed",
        drainAfterQueue = drains,
        probeEdit = probe,
    )

    @Test
    fun `offline examination create is queued with the client id and shown pending`() =
        runTest(dispatcher) {
            val store = InMemoryOutboxStore()
            val sender = RecordingSender(SendResult.Transient(503))
            val queue = MutationQueue(store, sender, idGenerator = { "exam-client-1" }, clock = { 7L })
            var drains = 0
            val repo = testExaminationRepository(FakeExaminationCache(), FakeExaminationGateway(), online = false)
            val vm = vm(queue, repo) { drains++ }
            advanceUntilIdle()

            vm.createExam("2026-12-09", "  ")
            advanceUntilIdle()

            val item = store.get("exam-client-1")!!
            assertEquals("POST", item.method)
            assertEquals("/examinations", item.path)
            assertEquals(OutboxStatus.PENDING, item.status)
            val body = item.payload.decodeToString()
            assertTrue("the client UUID must be the server idempotency key: $body", body.contains("\"id\":\"exam-client-1\""))
            assertTrue("the chosen date must be in the body: $body", body.contains("\"date\":\"2026-12-09\""))
            assertTrue("a blank note must be omitted: $body", !body.contains("\"notes\""))
            assertEquals("a queued create must not hit the network inline", 0, sender.calls.size)
            assertEquals("queueing must wake the drain", 1, drains)
            assertEquals(
                listOf("exam-client-1"),
                vm.state.value
                    .loadedPending()
                    .map { it.id },
            )
            assertNull(vm.state.value.loadedIssue())
        }

    @Test
    fun `a new ViewModel instance seeds the pending row from the store`() =
        runTest(dispatcher) {
            val store = InMemoryOutboxStore()
            store.enqueue(OutboxItem(id = "exam-client-1", method = "POST", path = "/examinations", createdAt = 7L))
            val queue = MutationQueue(store, RecordingSender(SendResult.Transient(503)), idGenerator = { "unused" }, clock = { 7L })
            val repo = testExaminationRepository(FakeExaminationCache(), FakeExaminationGateway(), online = false)

            val restarted = vm(queue, repo)
            advanceUntilIdle()

            assertEquals(
                "the outbox still holds the create after a restart",
                listOf("exam-client-1"),
                restarted.state.value
                    .loadedPending()
                    .map { it.id },
            )
        }

    @Test
    fun `draining the queued create removes the pending row`() =
        runTest(dispatcher) {
            val store = InMemoryOutboxStore()
            val sender = RecordingSender(SendResult.Success())
            val queue = MutationQueue(store, sender, idGenerator = { "unused" }, clock = { 7L })
            store.enqueue(OutboxItem(id = "exam-client-1", method = "POST", path = "/examinations", createdAt = 7L))
            val repo = testExaminationRepository(FakeExaminationCache(), FakeExaminationGateway(), online = true)
            val vm = vm(queue, repo)
            advanceUntilIdle()

            assertEquals(
                listOf("exam-client-1"),
                vm.state.value
                    .loadedPending()
                    .map { it.id },
            )

            runBlocking { SyncCoordinator(store, sender).drain(now = 1_000L) }
            assertNull("a clean send removes the outbox row", store.get("exam-client-1"))

            vm.reload()
            advanceUntilIdle()

            assertTrue(
                "the drained create no longer renders as pending",
                vm.state.value
                    .loadedPending()
                    .isEmpty(),
            )
        }

    @Test
    fun `a manual reading survives a restart and drains as exactly one sync payload`() =
        runTest(dispatcher) {
            val store = InMemoryOutboxStore()
            val idle = RecordingSender(SendResult.Transient(503))
            val firstQueue = MutationQueue(store, idle, idGenerator = { "reading-1" }, clock = { 7L })
            val repo = testExaminationRepository(FakeExaminationCache(), FakeExaminationGateway(), online = false)
            var drains = 0
            val first = vm(firstQueue, repo) { drains++ }
            advanceUntilIdle()

            first.addReading(HcType.HEART_RATE, 72.0)
            advanceUntilIdle()

            assertEquals("queueing must wake the drain", 1, drains)
            assertEquals("a queued reading must not hit the network inline", 0, idle.calls.size)
            val item = store.get("reading-1")!!
            assertEquals("POST", item.method)
            assertEquals("/sync", item.path)

            // Process restart: a fresh queue + ViewModel over the same store.
            val sender = RecordingSender(SendResult.Success())
            val restartedQueue = MutationQueue(store, sender, idGenerator = { "unused" }, clock = { 7L })
            vm(restartedQueue, repo)
            advanceUntilIdle()
            SyncCoordinator(store, sender).drain(now = 1_000L)

            assertEquals(
                "exactly one /sync request",
                1,
                sender.calls.count { it.first == "POST" && it.second == "/sync" },
            )
            val body =
                sender.calls
                    .single { it.first == "POST" && it.second == "/sync" }
                    .third
                    .decodeToString()
            val payload = SYNC_JSON.decodeFromString(SyncPayload.serializer(), body)
            assertEquals("manual", payload.sourceSystem)
            val record = payload.records!!.single()
            assertEquals("8867-4", record.code)
            assertEquals(72.0, record.value!!, 0.0)
            assertTrue("the drained reading is gone from the outbox", store.snapshot().isEmpty())
        }

    @Test
    fun `a flag-off probe hides the exam edit before any attempt`() =
        runTest(dispatcher) {
            val queue =
                MutationQueue(
                    InMemoryOutboxStore(),
                    RecordingSender(SendResult.Permanent(404, "feature_disabled")),
                    idGenerator = { "unused" },
                    clock = { 7L },
                )
            val repo = testExaminationRepository(FakeExaminationCache(), FakeExaminationGateway(), online = true)
            val vm = vm(queue, repo, probe = true)
            advanceUntilIdle()

            assertTrue("the edit affordance is hidden on load", vm.state.value.loadedExamEditDisabled())
        }

    @Test
    fun `a live probe shows the exam edit`() =
        runTest(dispatcher) {
            val queue =
                MutationQueue(
                    InMemoryOutboxStore(),
                    RecordingSender(SendResult.Permanent(400, "No updatable fields supplied.")),
                    idGenerator = { "unused" },
                    clock = { 7L },
                )
            val repo = testExaminationRepository(FakeExaminationCache(), FakeExaminationGateway(), online = true)
            val vm = vm(queue, repo, probe = true)
            advanceUntilIdle()

            assertFalse("a 400 proves the route is live", vm.state.value.loadedExamEditDisabled())
        }

    @Test
    fun `RecordsViewModel never posts an examination directly`() {
        val source = sourceFile("src/main/java/io/healthassistant/android/ui/RecordsViewModel.kt").readText()
        assertTrue(
            "examination creates must go through MutationQueue, not a direct POST",
            !source.contains("requestText(\"POST\", \"/examinations\""),
        )
    }

    private fun RecordsUiState.loadedPending(): List<PendingExamination> = (this as? RecordsUiState.Loaded)?.pending.orEmpty()

    private fun RecordsUiState.loadedIssue(): MutationIssue? = (this as? RecordsUiState.Loaded)?.mutationIssue

    private fun RecordsUiState.loadedExamEditDisabled(): Boolean = (this as? RecordsUiState.Loaded)?.examEditDisabled ?: false

    private fun sourceFile(path: String): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(6) {
            val candidate = File(dir, path)
            if (candidate.exists()) return candidate
            dir = dir?.parentFile
        }
        error("source file not found: $path (from ${System.getProperty("user.dir")})")
    }

    private companion object {
        val SYNC_JSON = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
    }
}

private class FakeExaminationCache : ExaminationCache {
    private val exams = MutableStateFlow<List<ExaminationSummary>>(emptyList())

    private fun upsert(rows: List<ExaminationSummary>) {
        val byId = exams.value.associateBy { it.id }.toMutableMap()
        rows.forEach { byId[it.id] = it }
        exams.value = byId.values.toList()
    }

    override suspend fun storeAll(exams: List<ExaminationSummary>) = upsert(exams)

    override suspend fun storeAllSynced(
        exams: List<ExaminationSummary>,
        meta: CacheRefreshMeta,
    ) = upsert(exams)

    override suspend fun reconcile(ids: List<String>) {
        exams.value = exams.value.filter { it.id in ids }
    }

    override suspend fun delete(id: String) {
        exams.value = exams.value.filterNot { it.id == id }
    }

    override fun observeAll(): Flow<List<ExaminationSummary>> = exams.asStateFlow()

    override fun observeById(id: String): Flow<ExaminationSummary?> = exams.map { rows -> rows.firstOrNull { it.id == id } }

    override suspend fun applyDeltas(rows: List<ExaminationDeltaRow>) = Unit

    override suspend fun clear() {
        exams.value = emptyList()
    }
}

private class FakeExaminationGateway(
    var exams: List<ExaminationSummary> = emptyList(),
) : ExaminationGateway {
    override suspend fun list(limit: Int): List<ExaminationSummary> = exams

    override suspend fun detail(id: String): ExaminationSummary = exams.first { it.id == id }
}

private fun testExaminationRepository(
    cache: ExaminationCache,
    gateway: ExaminationGateway,
    online: Boolean,
) = ExaminationRepository(cache, gateway, ConnectivityProvider { online }, FakeCacheMetaStore())
