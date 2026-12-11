package io.healthassistant.shared.data.repository

import io.healthassistant.shared.data.DocumentSummary
import io.healthassistant.shared.data.cache.CacheRefreshMeta
import io.healthassistant.shared.data.cache.DocumentCache
import io.healthassistant.shared.data.cache.DocumentDeltaRow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** A full 500-row page is possibly truncated; deletions must not be reconciled. */
class DocumentRepositoryPagingTest {
    private class FakeCache(
        initial: List<DocumentSummary>,
    ) : DocumentCache {
        val rows = MutableStateFlow(initial.associateBy { it.id })
        var reconciledIds: List<String>? = null
        var reconciledExam: Pair<String, List<String>>? = null

        override suspend fun storeAll(docs: List<DocumentSummary>) {
            rows.value = rows.value + docs.associateBy { it.id }
        }

        override suspend fun storeAllSynced(
            docs: List<DocumentSummary>,
            meta: CacheRefreshMeta,
        ) = storeAll(docs)

        override suspend fun reconcileForExam(
            examId: String,
            ids: List<String>,
        ) {
            reconciledExam = examId to ids
        }

        override suspend fun delete(id: String) {
            rows.value = rows.value - id
        }

        override fun observeForExam(examId: String): Flow<List<DocumentSummary>> = rows.map { it.values.toList() }

        override fun observeAll(): Flow<List<DocumentSummary>> = rows.map { it.values.toList() }

        override suspend fun applyDeltas(rows: List<DocumentDeltaRow>) = Unit

        override suspend fun reconcileAll(ids: List<String>) {
            reconciledIds = ids
            rows.value = rows.value.filterKeys { it in ids }
        }

        override suspend fun setLocalManifest(
            docId: String,
            localPath: String,
            cachedAtEpochMs: Long,
        ) = Unit

        override suspend fun clearLocalManifest(docId: String) = Unit

        override suspend fun clear() {
            rows.value = emptyMap()
        }
    }

    private class Gateway(
        private val docs: List<DocumentSummary>,
    ) : DocumentGateway {
        override suspend fun listForExam(examId: String): List<DocumentSummary> = docs

        override suspend fun listAll(limit: Int): List<DocumentSummary> = docs
    }

    @Test
    fun `a full 500-row page never deletes the rows it did not return`() =
        runTest {
            val cached = (0..500).map { DocumentSummary(id = "d$it", filename = "$it.pdf") }
            val page = (1..500).map { DocumentSummary(id = "d$it", filename = "$it.pdf") }
            val cache = FakeCache(cached)
            val repo =
                DocumentRepository(
                    cache,
                    Gateway(page),
                    ConnectivityProvider { true },
                    FakeCacheMetaStore(),
                )

            assertEquals(RefreshOutcome.REFRESHED, repo.refreshAll())

            assertFalse("a truncated page must not trigger reconciliation", cache.reconciledIds != null)
            assertEquals(501, cache.rows.value.size)
        }

    @Test
    fun `a full 500-row exam page never deletes the rows it did not return`() =
        runTest {
            val cached = (0..500).map { DocumentSummary(id = "d$it", filename = "$it.pdf") }
            val page = (1..500).map { DocumentSummary(id = "d$it", filename = "$it.pdf") }
            val cache = FakeCache(cached)
            val repo =
                DocumentRepository(
                    cache,
                    Gateway(page),
                    ConnectivityProvider { true },
                    FakeCacheMetaStore(),
                )

            assertEquals(RefreshOutcome.REFRESHED, repo.refreshForExam("exam-1"))

            assertFalse("a truncated exam page must not reconcile", cache.reconciledExam != null)
            assertEquals(501, cache.rows.value.size)
        }

    @Test
    fun `a page under the cap still reconciles soft-deleted rows`() =
        runTest {
            val cache = FakeCache(listOf(DocumentSummary(id = "gone"), DocumentSummary(id = "kept")))
            val repo =
                DocumentRepository(
                    cache,
                    Gateway(listOf(DocumentSummary(id = "kept"))),
                    ConnectivityProvider { true },
                    FakeCacheMetaStore(),
                )

            repo.refreshAll()

            assertEquals(listOf("kept"), cache.reconciledIds)
            assertEquals(setOf("kept"), cache.rows.value.keys)
        }
}
