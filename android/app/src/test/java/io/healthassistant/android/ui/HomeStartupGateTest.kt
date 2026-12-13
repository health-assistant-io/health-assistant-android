package io.healthassistant.android.ui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The initial-sync gate: the first network refresh waits for the first cache
 * emission (so the local read wins the SQLCipher connection pool), and a stalled
 * cache releases it after the bounded wait instead of hiding the refresh.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeStartupGateTest {
    @Test
    fun `waits for the first non-loading state`() =
        runTest {
            val state = MutableStateFlow(HomeUiState(loading = true))
            val gate = async { awaitFirstContent(state, timeoutMs = 1_000) }

            runCurrent()
            assertFalse("the gate must not pass while Home is still loading", gate.isCompleted)

            state.value = HomeUiState(loading = false)
            runCurrent()
            assertTrue(gate.await())
        }

    @Test
    fun `times out so a stalled cache cannot suppress the sync`() =
        runTest {
            val state = MutableStateFlow(HomeUiState(loading = true))

            assertFalse(awaitFirstContent(state, timeoutMs = 100))
        }
}
