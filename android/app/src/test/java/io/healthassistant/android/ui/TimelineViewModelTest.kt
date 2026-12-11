package io.healthassistant.android.ui

import io.healthassistant.shared.data.NetworkStatus
import io.healthassistant.shared.data.TimelineCacheSnapshot
import io.healthassistant.shared.data.TimelineCacheStore
import io.healthassistant.shared.data.TimelineFilter
import io.healthassistant.shared.data.TimelineGateway
import io.healthassistant.shared.data.TimelineGatewayResult
import io.healthassistant.shared.data.TimelineItem
import io.healthassistant.shared.data.TimelinePage
import io.healthassistant.shared.data.TimelineRepository
import io.healthassistant.shared.data.TimelineSource
import io.healthassistant.shared.time.Clock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The timeline feed's ordering rules: a filter change supersedes an in-flight
 * page (the old cursor must never be sent with the new filter), and an empty
 * cached page is an empty feed, not "nothing cached".
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TimelineViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private class MemoryCache : TimelineCacheStore {
        val rows = mutableMapOf<String, TimelineCacheSnapshot>()

        override suspend fun load(connectionId: String): TimelineCacheSnapshot? = rows[connectionId]

        override suspend fun save(
            connectionId: String,
            snapshot: TimelineCacheSnapshot,
        ) {
            rows[connectionId] = snapshot
        }

        override suspend fun clear(connectionId: String) {
            rows.remove(connectionId)
        }
    }

    /**
     * Cursors mimic the server: an opaque value whose index only makes sense
     * under the filter that issued it. The second "All" page is held until the
     * test releases it, so a filter change happens while it is in flight.
     */
    private class GatedGateway(
        private val allRows: List<TimelineItem>,
        private val documentRows: List<TimelineItem>,
    ) : TimelineGateway {
        val requests = mutableListOf<Pair<String?, String?>>()
        val staleStarted = CompletableDeferred<Unit>()
        private val staleGate = CompletableDeferred<Unit>()

        override suspend fun page(
            cursor: String?,
            filter: TimelineFilter,
            limit: Int,
        ): TimelineGatewayResult {
            requests += cursor to filter.typeParam
            val documents = filter.typeParam == TimelineSource.DOCUMENT.wire
            val rows = if (documents) documentRows else allRows
            val start = cursor?.filter { it.isDigit() }?.toIntOrNull() ?: 0
            if (!documents && cursor != null && start == limit) {
                staleStarted.complete(Unit)
                withContext(NonCancellable) { staleGate.await() }
            }
            val end = minOf(start + limit, rows.size)
            val prefix = if (documents) "doc-c" else "all-c"
            val next = if (end < rows.size) "$prefix$end" else null
            return TimelineGatewayResult.Page(TimelinePage(items = rows.subList(start, end), nextCursor = next))
        }

        fun releaseStale() = staleGate.complete(Unit)
    }

    private fun row(
        type: String,
        id: String,
        day: Int,
    ) = TimelineItem(type = type, id = id, title = id, subtitle = "row", date = "2026-01-%02dT09:00:00Z".format(day + 1))

    private fun repository(
        gateway: TimelineGateway,
        cache: TimelineCacheStore,
        online: Boolean = true,
    ) = TimelineRepository(
        gateway = gateway,
        cache = cache,
        network = NetworkStatus { online },
        clock = Clock { 1_000L },
        pageSize = 10,
    )

    @Test
    fun `a filter change during load-more discards the stale page and does not gap the new filter`() =
        runTest(dispatcher) {
            val all = (0 until 30).map { row("observation", "obs-$it", it) }
            val documents = (0 until 30).map { row("document", "doc-$it", it) }
            val gateway = GatedGateway(all, documents)
            val viewModel = TimelineViewModel(repository(gateway, MemoryCache()), "A")

            advanceUntilIdle()
            assertEquals(10, viewModel.state.value.items.size)

            viewModel.loadMore()
            advanceUntilIdle()
            assertTrue("the stale All page is in flight", gateway.staleStarted.isCompleted)

            viewModel.setTypes(setOf(TimelineSource.DOCUMENT))
            advanceUntilIdle()
            assertEquals(10, viewModel.state.value.items.size)
            assertTrue(
                viewModel.state.value.items
                    .all { it.type == "document" },
            )

            gateway.releaseStale()
            advanceUntilIdle()
            assertEquals("the late All page must not be applied", 10, viewModel.state.value.items.size)
            assertTrue(
                viewModel.state.value.items
                    .all { it.type == "document" },
            )

            viewModel.loadMore()
            advanceUntilIdle()
            assertEquals(
                "the new filter's cursor must resume at doc 10, not skip it",
                (0 until 20).map { "doc-$it" },
                viewModel.state.value.items
                    .map { it.id },
            )
            val lastRequest = gateway.requests.last()
            assertEquals("doc-c10", lastRequest.first)
            assertEquals("document", lastRequest.second)
        }

    @Test
    fun `an empty cached page is the empty state, not the offline one`() =
        runTest(dispatcher) {
            val cache = MemoryCache()
            cache.save(
                "A",
                TimelineCacheSnapshot(
                    filterKey = TimelineFilter().key,
                    items = emptyList(),
                    nextCursor = null,
                    hasMore = false,
                    cachedAtMs = 1_000L,
                ),
            )
            val viewModel = TimelineViewModel(repository(GatedGateway(emptyList(), emptyList()), cache, online = false), "A")

            advanceUntilIdle()

            assertEquals(TimelinePhase.EMPTY, viewModel.state.value.phase)
            assertTrue(
                viewModel.state.value.items
                    .isEmpty(),
            )
        }
}
