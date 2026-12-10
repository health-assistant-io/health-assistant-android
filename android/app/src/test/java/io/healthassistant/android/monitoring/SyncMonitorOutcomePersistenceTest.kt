package io.healthassistant.android.monitoring

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.healthassistant.shared.sync.InMemoryOutboxStore
import io.healthassistant.shared.sync.OutcomeCount
import io.healthassistant.shared.sync.SyncOutcome
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** W1.5: a non-zero `/sync` warning survives a restart until acknowledged, and
 *  a newer pass replaces it instead of accumulating across passes. */
@RunWith(RobolectricTestRunner::class)
class SyncMonitorOutcomePersistenceTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun repository() = SyncMonitorRepository(context, InMemoryOutboxStore())

    @Test
    fun `a non-zero outcome is persisted across repository instances`() =
        runBlocking {
            repository().acknowledgeOutcome()
            repository().recordSyncOutcome(
                SyncOutcome(possibleDuplicates = listOf(OutcomeCount("2339-0", 2))),
            )

            val restarted = repository()
            restarted.refresh()
            assertEquals(
                2,
                restarted.monitor.value.lastOutcome
                    ?.duplicateCount,
            )
        }

    @Test
    fun `an all-zero outcome does not erase an unacknowledged warning`() =
        runBlocking {
            repository().acknowledgeOutcome()
            val repo = repository()
            repo.recordSyncOutcome(SyncOutcome(rejected = listOf(OutcomeCount("8867-4", 1))))
            repo.recordSyncOutcome(SyncOutcome())

            assertEquals(
                1,
                repo.monitor.value.lastOutcome
                    ?.rejectedCount,
            )
        }

    @Test
    fun `a newer non-zero pass replaces the older warning`() =
        runBlocking {
            repository().acknowledgeOutcome()
            val repo = repository()
            repo.recordSyncOutcome(SyncOutcome(rejected = listOf(OutcomeCount("8867-4", 1))))
            repo.recordSyncResult("health_connect", emptyMap(), SyncStatus.Syncing)
            repo.recordSyncOutcome(SyncOutcome(mappingGaps = listOf(OutcomeCount("ha-power", 2))))

            assertEquals(
                0,
                repo.monitor.value.lastOutcome
                    ?.rejectedCount,
            )
            assertEquals(
                2,
                repo.monitor.value.lastOutcome
                    ?.mappingGapCount,
            )
        }

    @Test
    fun `acknowledging clears the persisted warning`() =
        runBlocking {
            repository().acknowledgeOutcome()
            repository().recordSyncOutcome(SyncOutcome(possibleDuplicates = listOf(OutcomeCount(null, 1))))
            repository().acknowledgeOutcome()

            val restarted = repository()
            restarted.refresh()
            assertNull(restarted.monitor.value.lastOutcome)
        }
}
