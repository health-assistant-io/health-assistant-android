package io.healthassistant.shared.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A burst of keystrokes is one bridge query, not one per character. */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchDebounceTest {
    @Test
    fun `a burst of keystrokes settles to the last value`() =
        runTest {
            val input = MutableSharedFlow<String>()
            val emitted = mutableListOf<String>()
            val job = launch { input.searchDebounced().toList(emitted) }
            runCurrent()

            input.emit("h")
            input.emit("he")
            input.emit("hea")
            input.emit("hear")
            runCurrent()
            assertTrue("nothing before the window closes", emitted.isEmpty())
            advanceTimeBy(SEARCH_DEBOUNCE_MS - 1)
            runCurrent()
            assertTrue(emitted.isEmpty())
            advanceTimeBy(2)
            runCurrent()
            assertEquals(listOf("hear"), emitted)
            job.cancel()
        }

    @Test
    fun `two separated bursts produce two queries`() =
        runTest {
            val emitted = mutableListOf<String>()
            val input =
                flow {
                    emit("ab")
                    delay(50)
                    emit("abc")
                    delay(SEARCH_DEBOUNCE_MS * 2)
                    emit("abcd")
                    delay(SEARCH_DEBOUNCE_MS * 2)
                }

            input.searchDebounced().toList(emitted)

            assertEquals(listOf("abc", "abcd"), emitted)
        }

    @Test
    fun `a query shorter than three characters is never accepted`() {
        assertEquals(null, SearchQuery.normalized("ab"))
        assertEquals(null, SearchQuery.normalized("  a  "))
        assertEquals("abc", SearchQuery.normalized("  abc "))
        assertEquals(SearchHint.IDLE, SearchQuery.hint(""))
        assertEquals(SearchHint.TOO_SHORT, SearchQuery.hint("ab"))
        assertEquals(SearchHint.READY, SearchQuery.hint("abc"))
    }

    @Test
    fun `the search body carries the query, types and limit`() {
        val body = searchRequest("metformin", listOf("medication", "document"), 5)
        assertEquals("metformin", body["q"]?.toString()?.trim('"'))
        assertEquals("medication,document", body["types"]?.toString()?.trim('"'))
        assertEquals("5", body["limit"]?.toString())
    }
}
