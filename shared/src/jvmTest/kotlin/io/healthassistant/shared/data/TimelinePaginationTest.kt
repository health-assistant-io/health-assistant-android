package io.healthassistant.shared.data

import io.healthassistant.shared.time.Clock
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The all-time timeline contract. A two-year fixture pages to the end with no
 * duplicate and no missing id; a second patient's rows never enter the feed;
 * a soft-deleted row is absent; a resumed cursor after a simulated process
 * kill continues without a gap; the flag-off and document-only cases are named
 * states rather than an empty timeline.
 */
class TimelinePaginationTest {
    private val fixedNow = 1_767_225_600_000L

    private class FakeGateway(
        private val itemsByConnection: Map<String, List<TimelineItem>>,
        private val connectionId: String,
        private val repeatBoundary: Boolean = false,
        private val result: TimelineGatewayResult? = null,
    ) : TimelineGateway {
        val requests = mutableListOf<Triple<String?, TimelineFilter, Int>>()

        override suspend fun page(
            cursor: String?,
            filter: TimelineFilter,
            limit: Int,
        ): TimelineGatewayResult {
            requests += Triple(cursor, filter, limit)
            result?.let { return it }
            val wanted = filter.types.map { it.wire }.toSet()
            val all =
                itemsByConnection[connectionId].orEmpty()
                    .filter { wanted.isEmpty() || it.type in wanted }
                    .filter { filter.from == null || (it.date?.take(10) ?: "") >= filter.from }
                    .sortedWith(compareByDescending<TimelineItem> { it.date ?: "" }.thenBy { it.key })
            val start = cursor?.removePrefix("c")?.toIntOrNull() ?: 0
            val end = minOf(start + limit, all.size)
            val slice = all.subList(start, end).toMutableList()
            if (repeatBoundary && start in 1 until all.size) slice.add(0, all[start - 1])
            val next = if (end < all.size) "c$end" else null
            return TimelineGatewayResult.Page(TimelinePage(items = slice, nextCursor = next))
        }
    }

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

    private fun item(
        source: String,
        id: String,
        date: String,
    ) = TimelineItem(type = source, id = id, title = id, subtitle = "row", date = "${date}T09:00:00Z")

    private fun day(index: Int): String {
        val date = java.time.LocalDate.of(2024, 1, 1).plusDays(index.toLong())
        return date.toString()
    }

    /** Two years: weekly observations, monthly exams/documents/events, daily doses. */
    private fun twoYearFixture(): List<TimelineItem> {
        val rows = mutableListOf<TimelineItem>()
        repeat(105) { rows += item("observation", "obs-$it", day(it * 7)) }
        repeat(24) { rows += item("examination", "exam-$it", day(it * 30)) }
        repeat(24) { rows += item("document", "doc-$it", day(it * 30 + 1)) }
        repeat(24) { rows += item("clinical_event", "event-$it", day(it * 30 + 2)) }
        repeat(730) { rows += item("dose", "dose-$it", day(it)) }
        return rows.sortedWith(compareByDescending<TimelineItem> { it.date ?: "" }.thenBy { it.key })
    }

    private fun repo(
        gateway: TimelineGateway,
        cache: TimelineCacheStore,
        online: Boolean = true,
        cacheTtlMs: Long = TimelineRepository.DEFAULT_CACHE_TTL_MS,
    ) = TimelineRepository(gateway, cache, NetworkStatus { online }, Clock { fixedNow }, pageSize = 25, cacheTtlMs = cacheTtlMs)

    private suspend fun drain(
        repository: TimelineRepository,
        connectionId: String,
        filter: TimelineFilter,
        first: TimelineResult.Content,
    ): TimelineResult.Content {
        var state = first.state
        var cachedAt = first.cachedAtMs
        while (state.hasMore) {
            val next = repository.more(connectionId, filter, state, cachedAt) as TimelineResult.Content
            state = next.state
            cachedAt = next.cachedAtMs
        }
        return TimelineResult.Content(state, first.fromCache, cachedAt)
    }

    @Test
    fun `two years of one patient page with no duplicate or missing id`() =
        runTest {
            val fixture = twoYearFixture()
            val gateway = FakeGateway(mapOf("A" to fixture), "A")
            val cache = MemoryCache()

            val first = repo(gateway, cache).load("A", TimelineFilter()) as TimelineResult.Content
            val done = drain(repo(gateway, cache), "A", TimelineFilter(), first)

            assertEquals("every row is reached exactly once", fixture.size, done.state.items.size)
            assertEquals(fixture.map { it.key }.toSet(), done.state.items.map { it.key }.toSet())
            assertEquals(done.state.items.size, done.state.items.map { it.key }.toSet().size)
            assertFalse("the last page reports no cursor", done.state.hasMore)
            assertNull(done.state.nextCursor)
            assertEquals("2024-01-01T09:00:00Z", done.state.items.last().date)
        }

    @Test
    fun `an overlapping server page is deduplicated without dropping a new row`() =
        runTest {
            val fixture = twoYearFixture()
            val gateway = FakeGateway(mapOf("A" to fixture), "A", repeatBoundary = true)
            val first = repo(gateway, MemoryCache()).load("A", TimelineFilter()) as TimelineResult.Content
            val done = drain(repo(gateway, MemoryCache()), "A", TimelineFilter(), first)
            assertEquals(fixture.size, done.state.items.size)
            assertEquals(fixture.map { it.key }.toSet(), done.state.items.map { it.key }.toSet())
        }

    @Test
    fun `a second patient never appears in the feed or the cache`() =
        runTest {
            val fixtureA = twoYearFixture()
            val fixtureB = (0 until 40).map { item("observation", "b-obs-$it", day(it)) }
            val gatewayA = FakeGateway(mapOf("A" to fixtureA, "B" to fixtureB), "A")
            val gatewayB = FakeGateway(mapOf("A" to fixtureA, "B" to fixtureB), "B")
            val cache = MemoryCache()

            val a = repo(gatewayA, cache).load("A", TimelineFilter()) as TimelineResult.Content
            val b = repo(gatewayB, cache).load("B", TimelineFilter()) as TimelineResult.Content
            val bIds = fixtureB.map { it.id }.toSet()

            assertTrue(a.state.items.none { it.id in bIds })
            assertTrue(b.state.items.all { it.id in bIds })
            assertTrue(cache.load("A")!!.items.none { it.id in bIds })
            assertTrue(cache.load("B")!!.items.all { it.id in bIds })
        }

    @Test
    fun `a soft-deleted record served from the cache is dropped by the next refresh`() =
        runTest {
            val live = twoYearFixture()
            val cache = MemoryCache()
            cache.save(
                "A",
                TimelineCacheSnapshot(
                    filterKey = TimelineFilter().key,
                    items = listOf(item("document", "soft-deleted", day(10))) + live.take(2),
                    nextCursor = "c3",
                    hasMore = true,
                    cachedAtMs = fixedNow - 1_000,
                ),
            )
            val repository = repo(FakeGateway(mapOf("A" to live), "A"), cache)

            val cached = repository.cached("A", TimelineFilter()) as TimelineResult.Content
            assertTrue("the cache-hit path really serves the stale row", cached.fromCache)
            assertTrue(cached.state.items.any { it.id == "soft-deleted" })

            val refreshed = repository.load("A", TimelineFilter()) as TimelineResult.Content
            assertTrue(refreshed.state.items.none { it.id == "soft-deleted" })
            assertTrue(cache.load("A")!!.items.none { it.id == "soft-deleted" })
            assertEquals(25, refreshed.state.items.size)
        }

    @Test
    fun `a cursor resumed after a kill continues with no duplicate or gap`() =
        runTest {
            val fixture = twoYearFixture()
            val gateway = FakeGateway(mapOf("A" to fixture), "A")
            val cache = MemoryCache()

            val firstRepo = repo(gateway, cache)
            var state = (firstRepo.load("A", TimelineFilter()) as TimelineResult.Content).state
            repeat(4) {
                state = (firstRepo.more("A", TimelineFilter(), state, null) as TimelineResult.Content).state
            }
            assertEquals("125 rows after five pages", 125, state.items.size)
            assertTrue(state.hasMore)

            val afterKill = repo(gateway, cache)
            val restored = afterKill.cached("A", TimelineFilter()) as TimelineResult.Content
            assertEquals(125, restored.state.items.size)
            assertEquals(state.nextCursor, restored.state.nextCursor)
            assertTrue(restored.fromCache)

            val done = drain(afterKill, "A", TimelineFilter(), restored)
            assertEquals(fixture.size, done.state.items.size)
            assertEquals(fixture.map { it.key }.toSet(), done.state.items.map { it.key }.toSet())
        }

    @Test
    fun `the client renders exactly the server's rows and never adds a document row`() =
        runTest {
            val serverRows =
                listOf(
                    item("observation", "o1", day(0)),
                    item("examination", "e1", day(1)),
                    item("clinical_event", "c1", day(2)),
                )
            val content =
                repo(FakeGateway(mapOf("A" to serverRows), "A"), MemoryCache()).load("A", TimelineFilter()) as TimelineResult.Content
            assertEquals(serverRows.size, content.state.items.size)
            assertEquals(serverRows.map { it.key }.toSet(), content.state.items.map { it.key }.toSet())
            assertTrue("the client must not synthesize a row the server omitted", content.state.items.none { it.type == "document" })
        }

    @Test
    fun `flag off is a named disabled state, never an empty timeline`() =
        runTest {
            val cache = MemoryCache()
            val gateway = FakeGateway(emptyMap(), "A", result = TimelineGatewayResult.FeatureDisabled)
            val result = repo(gateway, cache).load("A", TimelineFilter())
            assertEquals(TimelineResult.FeatureDisabled, result)
            assertNull("a disabled surface writes no cache", cache.load("A"))
        }

    @Test
    fun `a document-only credential's 403 is not permitted, not a crash`() =
        runTest {
            val cache = MemoryCache()
            val gateway = FakeGateway(emptyMap(), "A", result = TimelineGatewayResult.NotPermitted)
            val result = repo(gateway, cache).load("A", TimelineFilter())
            assertEquals(TimelineResult.NotPermitted, result)
            assertNull(cache.load("A"))
        }

    @Test
    fun `offline serves the cached page with a marker and no cache is named offline`() =
        runTest {
            val fixture = twoYearFixture()
            val cache = MemoryCache()
            val onlineRepo = repo(FakeGateway(mapOf("A" to fixture), "A"), cache)
            onlineRepo.load("A", TimelineFilter())

            val offline = repo(FakeGateway(emptyMap(), "A"), cache, online = false)
            val cached = offline.load("A", TimelineFilter()) as TimelineResult.Content
            assertTrue(cached.fromCache)
            assertEquals(fixedNow, cached.cachedAtMs!!)
            assertTrue(cached.state.items.isNotEmpty())

            assertEquals(
                TimelineResult.OfflineEmpty,
                repo(FakeGateway(emptyMap(), "A"), MemoryCache(), online = false).load("A", TimelineFilter()),
            )
        }

    @Test
    fun `a cached page older than the ttl is not served and is dropped`() =
        runTest {
            val cache = MemoryCache()
            val fresh = item("observation", "o1", day(0))
            cache.save(
                "A",
                TimelineCacheSnapshot(
                    filterKey = TimelineFilter().key,
                    items = listOf(fresh),
                    nextCursor = null,
                    hasMore = false,
                    cachedAtMs = fixedNow - 2_000,
                ),
            )

            val withinTtl = repo(FakeGateway(emptyMap(), "A"), cache, online = false, cacheTtlMs = 5_000)
            val served = withinTtl.load("A", TimelineFilter()) as TimelineResult.Content
            assertTrue(served.fromCache)
            assertEquals(listOf(fresh.key), served.state.items.map { it.key })

            val expired = repo(FakeGateway(emptyMap(), "A"), cache, online = false, cacheTtlMs = 1_000)
            assertEquals(TimelineResult.OfflineEmpty, expired.load("A", TimelineFilter()))
            assertNull("an expired snapshot is dropped", cache.load("A"))
        }

    @Test
    fun `type and date filters travel in the signed body, not the URL`() {
        val body =
            timelineRequest(
                cursor = "opaque-cursor",
                filter = TimelineFilter(
                    types = setOf(TimelineSource.DOCUMENT, TimelineSource.OBSERVATION),
                    from = "2021-01-01",
                ),
                limit = 25,
            )
        assertEquals("opaque-cursor", body["cursor"]?.toString()?.trim('"'))
        assertEquals("document,observation", body["type"]?.toString()?.trim('"'))
        assertEquals("2021-01-01", body["from"]?.toString()?.trim('"'))
        assertEquals("25", body["limit"]?.toString())
        assertNull(body["to"])
    }

    @Test
    fun `the timeline envelope decodes the bridge's wire keys`() {
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val page =
            json.decodeFromString(
                TimelinePage.serializer(),
                """{"data":[{"type":"dose","id":"d1","title":"Medication dose","subtitle":"taken","date":"2026-01-02T09:00:00Z"}],"cursor":"next","cached_at":"2026-01-02T10:00:00Z"}""",
            )
        assertEquals("dose", page.items.single().type)
        assertEquals("d1", page.items.single().id)
        assertEquals("taken", page.items.single().subtitle)
        assertEquals("next", page.nextCursor)
        assertEquals("2026-01-02T10:00:00Z", page.cachedAt)
    }

    @Test
    fun `the date range lowers the from bound by the selected window`() {
        val now = java.time.Instant.parse("2026-12-11T00:00:00Z").toEpochMilli()
        assertNull(TimelineDateRange.ALL.fromIso(now))
        assertEquals("2025-12-11", TimelineDateRange.LAST_YEAR.fromIso(now))
        assertEquals("2021-12-12", TimelineDateRange.LAST_5_YEARS.fromIso(now))
    }
}
