package io.healthassistant.shared.data.cache

import io.healthassistant.shared.data.TimelineCacheSnapshot
import io.healthassistant.shared.data.TimelineItem
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The JVM cache implementation round-trips one snapshot per connection. */
class FileTimelineCacheStoreTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun snapshot(id: String) =
        TimelineCacheSnapshot(
            filterKey = "|",
            items = listOf(TimelineItem(type = "dose", id = id, title = "Dose", date = "2026-01-01T00:00:00Z")),
            nextCursor = "c1",
            hasMore = true,
            cachedAtMs = 1_000L,
        )

    @Test
    fun `a snapshot round-trips and never crosses connections`() =
        runTest {
            val store = FileTimelineCacheStore(temp.root)
            store.save("connection-a", snapshot("a1"))
            store.save("connection-b", snapshot("b1"))

            val a = store.load("connection-a")!!
            val b = store.load("connection-b")!!
            assertEquals("a1", a.items.single().id)
            assertEquals("b1", b.items.single().id)
            assertEquals("c1", a.nextCursor)
            assertEquals(1_000L, a.cachedAtMs)

            store.clear("connection-a")
            assertNull(store.load("connection-a"))
            assertEquals("b1", store.load("connection-b")!!.items.single().id)
        }

    @Test
    fun `a corrupt file reads as no cache instead of crashing`() =
        runTest {
            val store = FileTimelineCacheStore(temp.root)
            temp.newFile("timeline-connection-c.json").writeText("{not json")
            assertNull(store.load("connection-c"))
        }
}
