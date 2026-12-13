package io.healthassistant.android.ui

import io.healthassistant.android.data.ServerReachability
import io.healthassistant.android.monitoring.SyncMonitor
import io.healthassistant.android.monitoring.SyncProgress
import org.junit.Assert.assertEquals
import org.junit.Test

/** Pure derivation for the Home header status chip ([homeStatus]). */
class HomeStatusTest {
    private fun monitor(
        active: Boolean = false,
        dead: Int = 0,
    ): SyncMonitor =
        SyncMonitor(
            progress =
                if (active) {
                    SyncProgress(active = true, processed = 5, total = 10, perTypeSynced = emptyMap(), perTypeFailed = emptyMap())
                } else {
                    null
                },
            outboxDeadLettered = dead,
        )

    private fun failed(lastSuccessAt: Long? = null): SyncMonitor =
        monitor().copy(
            sources =
                listOf(
                    io.healthassistant.android.monitoring.SourceState(
                        sourceId = "health_connect",
                        displayName = "Health Connect",
                        available = true,
                        permissionsGranted = true,
                        lastSyncAt = lastSuccessAt,
                        lastSyncStatus =
                            io.healthassistant.android.monitoring.SyncStatus
                                .Error("network timeout"),
                    ),
                ),
        )

    @Test
    fun `syncing wins over everything`() {
        assertEquals(HomeStatus.SYNCING, homeStatus(monitor(active = true), ServerReachability.ServerUnreachable))
        assertEquals(HomeStatus.SYNCING, homeStatus(monitor(active = true, dead = 5), ServerReachability.Online))
    }

    @Test
    fun `offline beats dead letters`() {
        assertEquals(HomeStatus.OFFLINE, homeStatus(monitor(dead = 3), ServerReachability.ServerUnreachable))
        assertEquals(HomeStatus.OFFLINE, homeStatus(monitor(), ServerReachability.NoInternet))
    }

    @Test
    fun `dead letters surface as attention`() {
        assertEquals(HomeStatus.NEEDS_ATTENTION, homeStatus(monitor(dead = 1), ServerReachability.Online))
    }

    @Test
    fun `otherwise up to date only with a known sync`() {
        assertEquals(HomeStatus.UP_TO_DATE, homeStatus(monitor(), ServerReachability.Online, knownSyncAtMs = 1L))
    }

    @Test
    fun `never synced when no successful sync is known`() {
        assertEquals(HomeStatus.NEVER_SYNCED, homeStatus(monitor(), ServerReachability.Online))
    }

    @Test
    fun `a failed sync never reads up to date`() {
        assertEquals(
            HomeStatus.SYNC_FAILED,
            homeStatus(failed(), ServerReachability.Online, knownSyncAtMs = null),
        )
        assertEquals(
            HomeStatus.SYNC_FAILED,
            homeStatus(failed(lastSuccessAt = 900L), ServerReachability.Online, knownSyncAtMs = 900L),
        )
    }

    @Test
    fun `a failed sync keeps the earlier success time`() {
        assertEquals(900L, knownSyncAtMs(failed(lastSuccessAt = 900L), cacheLastSuccessAtMs = 0L))
    }

    @Test
    fun `loading wins over an otherwise up to date status`() {
        assertEquals(
            HomeStatus.LOADING,
            homeStatus(monitor(), ServerReachability.Online, loading = true, knownSyncAtMs = 1L),
        )
    }

    @Test
    fun `known sync prefers the newest of cache and source stamps`() {
        val sourceSynced =
            monitor().copy(
                sources =
                    listOf(
                        io.healthassistant.android.monitoring.SourceState(
                            sourceId = "health_connect",
                            displayName = "Health Connect",
                            available = true,
                            permissionsGranted = true,
                            lastSyncAt = 900L,
                        ),
                    ),
            )
        assertEquals(900L, knownSyncAtMs(sourceSynced, 500L))
        assertEquals(1200L, knownSyncAtMs(sourceSynced, 1200L))
        assertEquals(null, knownSyncAtMs(monitor(), 0L))
    }
}
