package io.healthassistant.android.ui

import android.content.ContentResolver
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import io.healthassistant.android.data.DocumentUploadResult
import io.healthassistant.android.data.DocumentUploader
import io.healthassistant.bridge.BridgeClient
import io.healthassistant.shared.data.DocumentSummary
import io.healthassistant.shared.data.ExaminationSummary
import io.healthassistant.shared.data.cache.CacheRefreshMeta
import io.healthassistant.shared.data.cache.DocumentByteStore
import io.healthassistant.shared.data.cache.DocumentCache
import io.healthassistant.shared.data.cache.DocumentDeltaRow
import io.healthassistant.shared.data.cache.ExaminationCache
import io.healthassistant.shared.data.cache.ExaminationDeltaRow
import io.healthassistant.shared.data.repository.ConnectivityProvider
import io.healthassistant.shared.data.repository.DocumentByteGateway
import io.healthassistant.shared.data.repository.DocumentByteRepository
import io.healthassistant.shared.data.repository.DocumentGateway
import io.healthassistant.shared.data.repository.DocumentRepository
import io.healthassistant.shared.data.repository.ExaminationGateway
import io.healthassistant.shared.data.repository.ExaminationRepository
import io.healthassistant.shared.sync.InMemoryOutboxStore
import io.healthassistant.shared.sync.MutationQueue
import io.healthassistant.shared.sync.OutboxItem
import io.healthassistant.shared.sync.OutboxLane
import io.healthassistant.shared.sync.SendResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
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
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** BUG-012 — document uploads go through the durable LARGE lane and destructive
 *  actions are online-only with a visible "needs connection" failure. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ExaminationDetailViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val examId = "exam-1"

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun vm(
        queue: MutationQueue,
        uploader: DocumentUploader,
        online: Boolean = false,
        onDeleted: () -> Unit = {},
    ): ExaminationDetailViewModel {
        val meta = FakeCacheMetaStore()
        val examRepo =
            ExaminationRepository(DetailFakeExaminationCache(), DetailFakeExaminationGateway(), ConnectivityProvider { online }, meta)
        val docRepo =
            DocumentRepository(DetailFakeDocumentCache(), DetailFakeDocumentGateway(), ConnectivityProvider { online }, meta)
        val byteRepo =
            DocumentByteRepository(
                DetailFakeDocumentByteStore(),
                DetailFakeDocumentCache(),
                DetailFakeDocumentByteGateway(),
                ConnectivityProvider {
                    online
                },
            )
        return ExaminationDetailViewModel(
            client = BridgeClient("http://127.0.0.1:1", "test-integration"),
            examRepo = examRepo,
            docRepo = docRepo,
            byteRepo = byteRepo,
            examId = examId,
            queue = queue,
            uploadQueue = uploader,
        )
    }

    private class FakeUploader(
        private val store: InMemoryOutboxStore,
        private val id: String = "doc-client-1",
    ) : DocumentUploader {
        override suspend fun enqueue(
            examId: String,
            uri: Uri,
            resolver: ContentResolver,
        ): DocumentUploadResult {
            store.enqueue(
                OutboxItem(
                    id = id,
                    method = "POST",
                    path = "/examinations/$examId/documents",
                    payload = """{"filename":"scan.pdf"}""".encodeToByteArray(),
                    lane = OutboxLane.LARGE,
                    contentRef = "/files/scan.pdf",
                ),
            )
            return DocumentUploadResult.Queued(id, "scan.pdf")
        }

        override suspend fun enqueueStandalone(
            uri: Uri,
            resolver: ContentResolver,
            targetConnectionId: String?,
        ): DocumentUploadResult = enqueue("standalone", uri, resolver)

        override suspend fun enqueueBytes(
            bytes: ByteArray,
            filename: String,
            contentType: String?,
            targetConnectionId: String?,
        ): DocumentUploadResult = DocumentUploadResult.Failed("not used")

        override suspend fun cancel(
            id: String,
            connectionId: String?,
        ) = store.cancel(id)
    }

    @Test
    fun `offline upload queues through the LARGE lane and survives a new ViewModel`() =
        runTest(dispatcher) {
            val store = InMemoryOutboxStore()
            val sender = RecordingSender(SendResult.Transient(503))
            val queue = MutationQueue(store, sender, idGenerator = { "unused" }, clock = { 7L })
            val uploader = FakeUploader(store)
            val context = ApplicationProvider.getApplicationContext<android.content.Context>()
            val viewModel = vm(queue, uploader)
            advanceUntilIdle()

            viewModel.uploadDocument(Uri.parse("content://test/scan"), context)
            advanceUntilIdle()

            val item = store.get("doc-client-1")!!
            assertEquals(OutboxLane.LARGE, item.lane)
            assertEquals("/examinations/exam-1/documents", item.path)
            assertEquals("no inline network call for a queued upload", 0, sender.calls.size)
            assertEquals(
                listOf("doc-client-1"),
                viewModel.state.value.pendingUploads
                    .map { it.id },
            )

            val restarted = vm(queue, uploader)
            advanceUntilIdle()
            assertEquals(
                "the pending row is restored from the outbox after a restart",
                listOf("doc-client-1"),
                restarted.state.value.pendingUploads
                    .map { it.id },
            )
        }

    @Test
    fun `an offline exam delete is queued and pops immediately`() =
        runTest(dispatcher) {
            val store = InMemoryOutboxStore()
            val sender = RecordingSender(SendResult.Transient(503))
            val queue = MutationQueue(store, sender, idGenerator = { "del-1" }, clock = { 7L })
            var deleted = false
            val viewModel = vm(queue, FakeUploader(store))
            advanceUntilIdle()

            viewModel.deleteExam { deleted = true }
            advanceUntilIdle()

            assertTrue("a queued delete pops the screen", deleted)
            assertNull(viewModel.state.value.mutationIssue)
            val item = store.get("del-1")!!
            assertEquals("DELETE", item.method)
            assertEquals("/examinations/exam-1", item.path)
            assertTrue("nothing was sent inline", sender.calls.isEmpty())
        }

    @Test
    fun `offline re-extract is queued in the outbox`() =
        runTest(dispatcher) {
            val store = InMemoryOutboxStore()
            val sender = RecordingSender(SendResult.Transient(503))
            val queue = MutationQueue(store, sender, idGenerator = { "extract-1" }, clock = { 7L })
            val viewModel = vm(queue, FakeUploader(store))
            advanceUntilIdle()

            viewModel.reExtractDocument("doc-1")
            advanceUntilIdle()

            assertNull("a queued re-extract is not an error", viewModel.state.value.mutationIssue)
            val item = store.get("extract-1")!!
            assertEquals("POST", item.method)
            assertEquals("/documents/doc-1/extract", item.path)
            assertTrue("it drains later, not inline", sender.calls.isEmpty())
        }

    @Test
    fun `link and unlink go through the outbox as PATCH`() =
        runTest(dispatcher) {
            val store = InMemoryOutboxStore()
            val sender = RecordingSender(SendResult.Success())
            val queue = MutationQueue(store, sender, idGenerator = { "link-1" }, clock = { 7L })
            val viewModel = vm(queue, FakeUploader(store))
            advanceUntilIdle()

            viewModel.linkDocument("doc-1", "exam-2")
            advanceUntilIdle()
            assertEquals("PATCH", sender.calls.last().first)
            assertEquals("/documents/doc-1", sender.calls.last().second)
            assertTrue(
                sender.calls
                    .last()
                    .third
                    .decodeToString()
                    .contains("\"examination_id\":\"exam-2\""),
            )

            viewModel.unlinkDocument("doc-1")
            advanceUntilIdle()
            assertEquals("PATCH", sender.calls.last().first)
            assertTrue(
                "an unlink sends an explicit null",
                sender.calls
                    .last()
                    .third
                    .decodeToString()
                    .contains("\"examination_id\":null"),
            )
        }

    @Test
    fun `an offline document delete purges and queues the DELETE`() =
        runTest(dispatcher) {
            val store = InMemoryOutboxStore()
            val sender = RecordingSender(SendResult.Transient(503))
            val queue = MutationQueue(store, sender, idGenerator = { "del-doc-1" }, clock = { 7L })
            val viewModel = vm(queue, FakeUploader(store))
            advanceUntilIdle()

            viewModel.deleteDocument("doc-1")
            advanceUntilIdle()

            val item = store.get("del-doc-1")!!
            assertEquals("DELETE", item.method)
            assertEquals("/documents/doc-1", item.path)
        }

    @Test
    fun `ExaminationDetailViewModel never uploads directly`() {
        val source = sourceFile("src/main/java/io/healthassistant/android/ui/ExaminationDetailViewModel.kt").readText()
        assertTrue(
            "document uploads must go through the LARGE outbox lane, not BridgeUploads",
            !source.contains("BridgeUploads.uploadDocument"),
        )
    }

    private fun sourceFile(path: String): java.io.File {
        var dir: java.io.File? = java.io.File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(6) {
            val candidate = java.io.File(dir, path)
            if (candidate.exists()) return candidate
            dir = dir?.parentFile
        }
        error("source file not found: $path")
    }
}

private class DetailFakeExaminationCache : ExaminationCache {
    private val exams = MutableStateFlow<List<ExaminationSummary>>(emptyList())

    override suspend fun storeAll(exams: List<ExaminationSummary>) = upsert(exams)

    override suspend fun storeAllSynced(
        exams: List<ExaminationSummary>,
        meta: CacheRefreshMeta,
    ) = upsert(exams)

    override suspend fun reconcile(ids: List<String>) = Unit

    override suspend fun delete(id: String) {
        exams.value = exams.value.filterNot { it.id == id }
    }

    override fun observeAll(): Flow<List<ExaminationSummary>> = exams

    override fun observeById(id: String): Flow<ExaminationSummary?> = exams.map { rows -> rows.firstOrNull { it.id == id } }

    override suspend fun applyDeltas(rows: List<ExaminationDeltaRow>) = Unit

    override suspend fun clear() {
        exams.value = emptyList()
    }

    private fun upsert(rows: List<ExaminationSummary>) {
        val byId = exams.value.associateBy { it.id }.toMutableMap()
        rows.forEach { byId[it.id] = it }
        exams.value = byId.values.toList()
    }
}

private class DetailFakeExaminationGateway : ExaminationGateway {
    override suspend fun list(limit: Int): List<ExaminationSummary> = emptyList()

    override suspend fun detail(id: String): ExaminationSummary = ExaminationSummary(id = id)
}

private class DetailFakeDocumentCache : DocumentCache {
    private val docs = MutableStateFlow<List<DocumentSummary>>(emptyList())

    override suspend fun storeAll(docs: List<DocumentSummary>) = upsert(docs)

    override suspend fun storeAllSynced(
        docs: List<DocumentSummary>,
        meta: CacheRefreshMeta,
    ) = upsert(docs)

    override suspend fun reconcileForExam(
        examId: String,
        ids: List<String>,
    ) = Unit

    override suspend fun delete(id: String) {
        docs.value = docs.value.filterNot { it.id == id }
    }

    override fun observeForExam(examId: String): Flow<List<DocumentSummary>> = docs

    override fun observeAll(): Flow<List<DocumentSummary>> = docs

    override suspend fun applyDeltas(rows: List<DocumentDeltaRow>) = Unit

    override suspend fun reconcileAll(ids: List<String>) = Unit

    override suspend fun setLocalManifest(
        docId: String,
        localPath: String,
        cachedAtEpochMs: Long,
    ) = Unit

    override suspend fun clearLocalManifest(docId: String) = Unit

    override suspend fun clear() {
        docs.value = emptyList()
    }

    private fun upsert(rows: List<DocumentSummary>) {
        val byId = docs.value.associateBy { it.id }.toMutableMap()
        rows.forEach { byId[it.id] = it }
        docs.value = byId.values.toList()
    }
}

private class DetailFakeDocumentGateway : DocumentGateway {
    override suspend fun listForExam(examId: String): List<DocumentSummary> = emptyList()

    override suspend fun listAll(limit: Int): List<DocumentSummary> = emptyList()
}

private class DetailFakeDocumentByteGateway : DocumentByteGateway {
    override suspend fun content(docId: String): ByteArray = ByteArray(0)

    override suspend fun preview(
        docId: String,
        page: Int?,
    ): ByteArray = ByteArray(0)
}

private class DetailFakeDocumentByteStore : DocumentByteStore {
    override fun read(docId: String): ByteArray? = null

    override fun write(
        docId: String,
        bytes: ByteArray,
    ) = Unit

    override fun delete(docId: String) = Unit

    override fun totalBytes(): Long = 0L

    override fun evictLRU(capBytes: Long): List<String> = emptyList()

    override fun clear() = Unit
}
