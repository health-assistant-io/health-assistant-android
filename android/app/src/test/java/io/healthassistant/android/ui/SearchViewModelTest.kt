package io.healthassistant.android.ui

import io.healthassistant.shared.data.NetworkStatus
import io.healthassistant.shared.data.SEARCH_DEBOUNCE_MS
import io.healthassistant.shared.data.SearchGateway
import io.healthassistant.shared.data.SearchGatewayResult
import io.healthassistant.shared.data.SearchHit
import io.healthassistant.shared.data.SearchRunner
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * Search ordering: the newest query wins. A slow older request — a debounced
 * query or an explicit retry — must not overwrite the result of the query the
 * user typed after it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private class GatedSearchGateway : SearchGateway {
        var alphaStarts = 0
            private set
        var slowAlpha = false
        var surviveCancellation = false

        private val alphaGate = CompletableDeferred<Unit>()

        override suspend fun search(
            q: String,
            types: List<String>?,
            limit: Int,
        ): SearchGatewayResult {
            if (q == "alpha") {
                alphaStarts += 1
                if (slowAlpha) {
                    if (surviveCancellation) {
                        withContext(NonCancellable) { alphaGate.await() }
                    } else {
                        alphaGate.await()
                    }
                }
                return SearchGatewayResult.Results(listOf(hit("a1", "Alpha")))
            }
            return SearchGatewayResult.Results(listOf(hit("b1", "Beta")))
        }

        fun releaseAlpha() = alphaGate.complete(Unit)

        private fun hit(
            id: String,
            label: String,
        ) = SearchHit(type = "document", id = id, label = label, subtitle = null, date = null)
    }

    private fun viewModel(gateway: SearchGateway) = SearchViewModel(SearchRunner(gateway, NetworkStatus { true }))

    @Test
    fun `a slow older query cannot overwrite a newer result`() =
        runTest(dispatcher) {
            val gateway = GatedSearchGateway().apply { slowAlpha = true }
            val viewModel = viewModel(gateway)

            viewModel.onQueryChange("alpha")
            advanceTimeBy(SEARCH_DEBOUNCE_MS + 1)
            advanceUntilIdle()
            assertEquals("the older query is in flight", 1, gateway.alphaStarts)

            viewModel.onQueryChange("beta")
            advanceTimeBy(SEARCH_DEBOUNCE_MS + 1)
            advanceUntilIdle()
            assertEquals(listOf("b1"), resultIds(viewModel))

            gateway.releaseAlpha()
            advanceUntilIdle()
            assertEquals("the late alpha result must be dropped", listOf("b1"), resultIds(viewModel))
            assertEquals(SearchPhase.RESULTS, viewModel.state.value.phase)
        }

    @Test
    fun `a slow retry cannot overwrite the query typed after it`() =
        runTest(dispatcher) {
            val gateway = GatedSearchGateway()
            val viewModel = viewModel(gateway)

            viewModel.onQueryChange("alpha")
            advanceTimeBy(SEARCH_DEBOUNCE_MS + 1)
            advanceUntilIdle()
            assertEquals(listOf("a1"), resultIds(viewModel))

            gateway.slowAlpha = true
            gateway.surviveCancellation = true
            viewModel.retry()
            advanceUntilIdle()
            assertEquals("the retry is the second alpha run", 2, gateway.alphaStarts)

            viewModel.onQueryChange("beta")
            advanceTimeBy(SEARCH_DEBOUNCE_MS + 1)
            advanceUntilIdle()
            assertEquals(listOf("b1"), resultIds(viewModel))

            gateway.releaseAlpha()
            advanceUntilIdle()
            assertEquals("the older retry must not overwrite beta", listOf("b1"), resultIds(viewModel))
            assertEquals(SearchPhase.RESULTS, viewModel.state.value.phase)
        }

    private fun resultIds(viewModel: SearchViewModel): List<String> =
        viewModel.state.value.groups
            .flatMap { it.hits }
            .map { it.id }
}
