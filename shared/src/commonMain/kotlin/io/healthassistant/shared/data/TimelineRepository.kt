package io.healthassistant.shared.data

import io.healthassistant.shared.time.Clock
import io.healthassistant.shared.time.SystemClock
import kotlinx.serialization.Serializable

/** A device-local connectivity check; the app binds the Android implementation. */
fun interface NetworkStatus {
    fun isOnline(): Boolean
}

/** One cached timeline view: the accumulated feed plus the cursor to resume. */
@Serializable
data class TimelineCacheSnapshot(
    val filterKey: String,
    val items: List<TimelineItem> = emptyList(),
    val nextCursor: String? = null,
    val hasMore: Boolean = true,
    val cachedAtMs: Long,
)

/**
 * Persists one connection's timeline view. Implementations are bound to a
 * single connection id by the caller, so a cached page can never describe
 * another patient.
 */
interface TimelineCacheStore {
    suspend fun load(connectionId: String): TimelineCacheSnapshot?

    suspend fun save(
        connectionId: String,
        snapshot: TimelineCacheSnapshot,
    )

    suspend fun clear(connectionId: String)
}

/** The repository's named outcomes — no screen has to decode an exception. */
sealed interface TimelineResult {
    data class Content(
        val state: TimelinePagingState,
        val fromCache: Boolean,
        val cachedAtMs: Long?,
    ) : TimelineResult

    data object FeatureDisabled : TimelineResult

    data object NotPermitted : TimelineResult

    data object OfflineEmpty : TimelineResult

    data class Failed(val message: String? = null) : TimelineResult
}

/**
 * Offline-first timeline reads. Online, every page is fetched through
 * [TimelineGateway] and the merged state is saved; offline (or after a
 * transport failure) the saved snapshot for the exact filter is served with
 * [TimelineResult.Content.fromCache] set, and with no snapshot the result is
 * [TimelineResult.OfflineEmpty] rather than an empty feed. A disabled or
 * forbidden surface never falls back to the cache: those are named states.
 */
class TimelineRepository(
    private val gateway: TimelineGateway,
    private val cache: TimelineCacheStore,
    private val network: NetworkStatus,
    private val clock: Clock = SystemClock,
    pageSize: Int = TimelinePager.DEFAULT_PAGE_SIZE,
    private val cacheTtlMs: Long = DEFAULT_CACHE_TTL_MS,
) {
    private val pager = TimelinePager(gateway, pageSize)

    /** Fetch the first page (or serve the cache when there is no network). */
    suspend fun load(
        connectionId: String,
        filter: TimelineFilter,
    ): TimelineResult {
        if (!network.isOnline()) return cached(connectionId, filter)
        return when (val load = pager.load(TimelinePagingState(), filter)) {
            is TimelineLoad.Page -> store(connectionId, filter, load.state)
            TimelineLoad.FeatureDisabled -> TimelineResult.FeatureDisabled
            TimelineLoad.NotPermitted -> TimelineResult.NotPermitted
            TimelineLoad.Unavailable -> cached(connectionId, filter, fallback = TimelineResult.Failed())
        }
    }

    /** Ask the cache for the last view (used on first composition / offline). */
    suspend fun cached(
        connectionId: String,
        filter: TimelineFilter,
        fallback: TimelineResult = TimelineResult.OfflineEmpty,
    ): TimelineResult {
        val snapshot = cache.load(connectionId)?.takeIf { it.filterKey == filter.key } ?: return fallback
        if (!snapshot.isFresh(clock.nowMs(), cacheTtlMs)) {
            cache.clear(connectionId)
            return fallback
        }
        return TimelineResult.Content(
            state = snapshot.state(),
            fromCache = true,
            cachedAtMs = snapshot.cachedAtMs,
        )
    }

    /** Read one more page from [state]'s cursor; offline keeps the rows on screen. */
    suspend fun more(
        connectionId: String,
        filter: TimelineFilter,
        state: TimelinePagingState,
        cachedAtMs: Long?,
    ): TimelineResult {
        if (!network.isOnline()) {
            return if (state.items.isEmpty()) {
                TimelineResult.OfflineEmpty
            } else {
                TimelineResult.Content(state, fromCache = true, cachedAtMs = cachedAtMs)
            }
        }
        return when (val load = pager.load(state, filter)) {
            is TimelineLoad.Page -> store(connectionId, filter, load.state)
            TimelineLoad.FeatureDisabled -> TimelineResult.FeatureDisabled
            TimelineLoad.NotPermitted -> TimelineResult.NotPermitted
            TimelineLoad.Unavailable ->
                if (state.items.isEmpty()) {
                    cached(connectionId, filter, fallback = TimelineResult.Failed())
                } else {
                    TimelineResult.Content(state, fromCache = true, cachedAtMs = cachedAtMs)
                }
        }
    }

    private suspend fun store(
        connectionId: String,
        filter: TimelineFilter,
        state: TimelinePagingState,
    ): TimelineResult.Content {
        val at = clock.nowMs()
        cache.save(
            connectionId,
            TimelineCacheSnapshot(
                filterKey = filter.key,
                items = state.items,
                nextCursor = state.nextCursor,
                hasMore = state.hasMore,
                cachedAtMs = at,
            ),
        )
        return TimelineResult.Content(state, fromCache = false, cachedAtMs = at)
    }

    companion object {
        /** A cached page is shown offline for at most 30 days. */
        const val DEFAULT_CACHE_TTL_MS: Long = 30L * 24 * 60 * 60 * 1000
    }
}

private fun TimelineCacheSnapshot.isFresh(
    nowMs: Long,
    ttlMs: Long,
): Boolean = nowMs - cachedAtMs <= ttlMs

private fun TimelineCacheSnapshot.state(): TimelinePagingState =
    TimelinePagingState(
        items = items,
        seen = items.map { it.key }.toSet(),
        nextCursor = nextCursor,
        hasMore = hasMore,
        loadedOnce = items.isNotEmpty() || nextCursor != null || !hasMore,
    )
