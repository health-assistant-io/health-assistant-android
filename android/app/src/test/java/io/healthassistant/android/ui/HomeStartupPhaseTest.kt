package io.healthassistant.android.ui

import io.healthassistant.android.data.ServerReachability
import io.healthassistant.android.monitoring.SyncMonitor
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * The Home startup state machine: "no readings yet" is a claim about the
 * record, so it may only be emitted after the first cache read has completed.
 * A slow read renders [HomeContentPhase.LOADING], never [HomeContentPhase.EMPTY].
 */
class HomeStartupPhaseTest {
    @Test
    fun `a delayed cache read goes loading then content and never empty`() =
        runTest {
            val phases = mutableListOf<HomeContentPhase>()
            var loading = true
            phases += homeContentPhase(loading, readingCount = 0)

            val cache =
                flow {
                    delay(5_000)
                    emit(3)
                }
            cache.collect { rows ->
                loading = false
                phases += homeContentPhase(loading, rows)
            }

            assertEquals(listOf(HomeContentPhase.LOADING, HomeContentPhase.CONTENT), phases)
            assertFalse(phases.contains(HomeContentPhase.EMPTY))
        }

    @Test
    fun `empty is a claim only after the read completes`() {
        assertEquals(HomeContentPhase.LOADING, homeContentPhase(loading = true, readingCount = 0))
        assertEquals(HomeContentPhase.EMPTY, homeContentPhase(loading = false, readingCount = 0))
        assertEquals(HomeContentPhase.CONTENT, homeContentPhase(loading = false, readingCount = 1))
    }

    @Test
    fun `offline path still yields cached content`() =
        runTest {
            val cached =
                flow {
                    delay(2_000)
                    emit(2)
                }
            val phases = mutableListOf<HomeContentPhase>()
            cached.collect { rows -> phases += homeContentPhase(loading = false, readingCount = rows) }

            assertEquals(HomeContentPhase.CONTENT, phases.single())
            assertEquals(
                HomeStatus.OFFLINE,
                homeStatus(
                    monitor = SyncMonitor(),
                    reachability = ServerReachability.NoInternet,
                    loading = false,
                    knownSyncAtMs = 1L,
                ),
            )
        }
}
