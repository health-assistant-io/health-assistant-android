package io.healthassistant.shared.data

/**
 * One read from `POST /timeline`. The platform implementation maps the bridge
 * error vocabulary onto this closed set so the pager and the screen never have
 * to understand HTTP.
 */
sealed interface TimelineGatewayResult {
    data class Page(val page: TimelinePage) : TimelineGatewayResult

    data object FeatureDisabled : TimelineGatewayResult

    data object NotPermitted : TimelineGatewayResult

    data object Unavailable : TimelineGatewayResult
}

/** A single timeline page read; one call, one page. */
fun interface TimelineGateway {
    suspend fun page(
        cursor: String?,
        filter: TimelineFilter,
        limit: Int,
    ): TimelineGatewayResult
}

/**
 * The merge state across pages. [items] is the accumulated feed, [seen] the
 * identity set that makes an overlapping server page harmless, [nextCursor] the
 * opaque cursor for the next read, and [hasMore] false once a page reports no
 * cursor. The data class is serialisable by construction (the cache stores a
 * snapshot), so a process kill can resume from [nextCursor] without a gap.
 */
data class TimelinePagingState(
    val items: List<TimelineItem> = emptyList(),
    val seen: Set<String> = emptySet(),
    val nextCursor: String? = null,
    val hasMore: Boolean = true,
    val loadedOnce: Boolean = false,
) {
    /** Append a page, dropping any row already in the feed. */
    fun append(page: TimelinePage): TimelinePagingState {
        val fresh = page.items.filter { it.type.isNotBlank() && it.id.isNotBlank() && it.key !in seen }
        return copy(
            items = items + fresh,
            seen = seen + fresh.map { it.key },
            nextCursor = page.nextCursor,
            hasMore = page.nextCursor != null,
            loadedOnce = true,
        )
    }
}

sealed interface TimelineLoad {
    data class Page(val state: TimelinePagingState) : TimelineLoad

    data object FeatureDisabled : TimelineLoad

    data object NotPermitted : TimelineLoad

    data object Unavailable : TimelineLoad
}

/**
 * Cursor pager: it owns no state, it only turns one [TimelineGateway] read into
 * the next [TimelinePagingState]. Calling [load] with [TimelinePagingState.nextCursor]
 * is the only way to move forward, so a page can never be fetched twice by
 * accident and a retry repeats the same cursor.
 */
class TimelinePager(
    private val gateway: TimelineGateway,
    private val pageSize: Int = DEFAULT_PAGE_SIZE,
) {
    suspend fun load(
        state: TimelinePagingState,
        filter: TimelineFilter,
    ): TimelineLoad =
        when (val result = gateway.page(state.nextCursor, filter, pageSize)) {
            is TimelineGatewayResult.Page -> TimelineLoad.Page(state.append(result.page))
            TimelineGatewayResult.FeatureDisabled -> TimelineLoad.FeatureDisabled
            TimelineGatewayResult.NotPermitted -> TimelineLoad.NotPermitted
            TimelineGatewayResult.Unavailable -> TimelineLoad.Unavailable
        }

    companion object {
        const val DEFAULT_PAGE_SIZE = 50
    }
}
