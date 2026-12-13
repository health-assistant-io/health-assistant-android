package io.healthassistant.android.monitoring

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.healthassistant.android.data.ServerReachability
import io.healthassistant.android.ui.HomeContentPhase
import io.healthassistant.android.ui.HomeStatus
import io.healthassistant.android.ui.homeContentPhase
import io.healthassistant.android.ui.homeStatus
import io.healthassistant.android.ui.knownSyncAtMs
import io.healthassistant.shared.sync.InMemoryOutboxStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** `lastSyncAt` means "a sync succeeded at": an error (or a skipped read) must
 *  never advance it, and a failure must not overwrite an earlier success. The
 *  Home chip derives its state from that stamp, so these also pin the chip. */
@RunWith(RobolectricTestRunner::class)
class SyncMonitorLastSuccessTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun repository() = SyncMonitorRepository(context, InMemoryOutboxStore())

    private fun source(repo: SyncMonitorRepository) =
        repo.monitor.value.sources
            .single { it.sourceId == "health_connect" }

    @Test
    fun `a failed sync does not advance the last successful sync stamp`() =
        runBlocking {
            val repo = repository()
            repo.resetCounts()

            repo.recordSyncResult("health_connect", emptyMap(), SyncStatus.Error("network timeout"))

            assertNull(source(repo).lastSyncAt)
            assertTrue(source(repo).lastSyncStatus is SyncStatus.Error)
            assertTrue(repo.monitor.value.lastSyncFailed)
        }

    @Test
    fun `a failed sync after a success still reports the earlier success time`() =
        runBlocking {
            val repo = repository()
            repo.resetCounts()
            repo.recordSyncResult("health_connect", emptyMap(), SyncStatus.Success(4))
            val succeededAt = source(repo).lastSyncAt
            assertTrue(succeededAt != null)

            delay(10L)
            repo.recordSyncResult("health_connect", emptyMap(), SyncStatus.Error("HTTP 500"))

            val monitor = repo.monitor.value
            assertEquals(succeededAt, source(repo).lastSyncAt)
            assertTrue(source(repo).lastSyncStatus is SyncStatus.Error)
            assertEquals(succeededAt, knownSyncAtMs(monitor, cacheLastSuccessAtMs = null))
            assertEquals(
                HomeStatus.SYNC_FAILED,
                homeStatus(monitor, ServerReachability.Online, knownSyncAtMs = knownSyncAtMs(monitor, null)),
            )
        }

    @Test
    fun `a successful sync does advance the last successful sync stamp`() =
        runBlocking {
            val repo = repository()
            repo.resetCounts()
            repo.recordSyncResult("health_connect", emptyMap(), SyncStatus.Reading)
            assertNull(source(repo).lastSyncAt)

            val before = System.currentTimeMillis()
            repo.recordSyncResult("health_connect", emptyMap(), SyncStatus.Success(7))

            val stamp = source(repo).lastSyncAt
            assertTrue(stamp != null && stamp >= before)
        }

    @Test
    fun `a failed sync on an empty record never reads as a synced empty record`() =
        runBlocking {
            val repo = repository()
            repo.resetCounts()

            repo.recordSyncResult("health_connect", emptyMap(), SyncStatus.Error("read failed"))

            val monitor = repo.monitor.value
            val knownSync = knownSyncAtMs(monitor, cacheLastSuccessAtMs = null)
            assertNull(knownSync)
            assertEquals(
                HomeStatus.SYNC_FAILED,
                homeStatus(monitor, ServerReachability.Online, knownSyncAtMs = knownSync),
            )
            assertEquals(HomeContentPhase.EMPTY, homeContentPhase(loading = false, readingCount = 0))
        }
}
