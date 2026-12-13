package io.healthassistant.android.ui

import io.healthassistant.android.data.ServerReachability
import io.healthassistant.android.monitoring.SyncMonitor
import io.healthassistant.android.monitoring.SyncProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    /** The screen may not contradict itself: an "Up to date" chip can never be
     *  paired with an empty-state sentence that promises a sync will produce
     *  readings. Exhaustive over every reachability × loading × known-sync
     *  combination the screen can be in. */
    @Test
    fun `up to date is never paired with a promise that syncing helps`() {
        val reachabilities =
            listOf(
                ServerReachability.Online,
                ServerReachability.NoInternet,
                ServerReachability.ServerUnreachable,
            )
        for (reachability in reachabilities) {
            for (loading in listOf(false, true)) {
                for (dead in listOf(0, 2)) {
                    for (knownSync in listOf(null, 1L)) {
                        val status = homeStatus(monitor(dead = dead), reachability, loading, knownSync)
                        val hint = homeEmptyHint(knownSync)
                        assertFalse(
                            "homeStatus=$status paired with an empty hint that invites a sync",
                            status == HomeStatus.UP_TO_DATE && hint == HomeEmptyHint.INVITE_SYNC,
                        )
                    }
                }
            }
        }
    }

    /** A record that synced and came back empty never tells the user to sync
     *  again; a never-synced record may. */
    @Test
    fun `the empty hint follows whether a sync is known`() {
        assertEquals(HomeEmptyHint.NO_READINGS, homeEmptyHint(1L))
        assertEquals(HomeEmptyHint.INVITE_SYNC, homeEmptyHint(null))
    }

    /** The header keeps one row at the default font scale and gives the
     *  wordmark its own row above it, so no word can be split at a character. */
    @Test
    fun `the header stacks above the default font scale`() {
        assertEquals(HomeHeaderLayout.INLINE, homeHeaderLayout(1.0f))
        assertEquals(HomeHeaderLayout.STACKED, homeHeaderLayout(1.3f))
        assertEquals(HomeHeaderLayout.STACKED, homeHeaderLayout(2.0f))
    }
}
