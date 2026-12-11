package io.healthassistant.android.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.healthassistant.shared.data.TimelineFilter
import io.healthassistant.shared.data.TimelineItem
import io.healthassistant.shared.data.TimelinePagingState
import io.healthassistant.shared.data.TimelineRepository
import io.healthassistant.shared.data.TimelineResult
import io.healthassistant.shared.data.TimelineSource
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class TimelinePhase { LOADING, CONTENT, EMPTY, OFFLINE, DISABLED, NOT_PERMITTED, ERROR }

data class TimelineUiState(
    val phase: TimelinePhase = TimelinePhase.LOADING,
    val items: List<TimelineItem> = emptyList(),
    val filter: TimelineFilter = TimelineFilter(),
    val hasMore: Boolean = false,
    val loadingMore: Boolean = false,
    val refreshing: Boolean = false,
    val fromCache: Boolean = false,
    val cachedAtMs: Long? = null,
)

/**
 * The all-time timeline: the first page on open, cursor paging on demand, a
 * type/date filter that resets the cursor, and pull-to-refresh. A disabled or
 * forbidden surface becomes a named phase; it never renders as "no records".
 */
class TimelineViewModel(
    private val repository: TimelineRepository,
    private val connectionId: String,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    private val mutableState = MutableStateFlow(TimelineUiState())
    val state: StateFlow<TimelineUiState> = mutableState

    private var paging = TimelinePagingState()
    private var generation = 0
    private var loadJob: Job? = null
    private var pagingJob: Job? = null

    init {
        reload()
    }

    fun setTypes(types: Set<TimelineSource>) {
        updateFilter(mutableState.value.filter.copy(types = types))
    }

    fun setDateRange(range: io.healthassistant.shared.data.TimelineDateRange) {
        updateFilter(mutableState.value.filter.copy(dateRange = range, from = range.fromIso(nowMs())))
    }

    /**
     * Any filter change supersedes every in-flight read: the generation is
     * bumped before the new load starts, so a late page from the previous
     * filter (and its cursor) can never be applied to the new one.
     */
    private fun updateFilter(filter: TimelineFilter) {
        invalidate()
        paging = TimelinePagingState()
        mutableState.update { it.copy(filter = filter, items = emptyList(), phase = TimelinePhase.LOADING) }
        startLoad(filter, refreshing = false, generation = generation)
    }

    fun reload() {
        startLoad(mutableState.value.filter, refreshing = false, generation = invalidate())
    }

    fun refresh() {
        startLoad(mutableState.value.filter, refreshing = true, generation = invalidate())
    }

    private fun invalidate(): Int {
        generation += 1
        loadJob?.cancel()
        pagingJob?.cancel()
        pagingJob = null
        return generation
    }

    private fun startLoad(
        filter: TimelineFilter,
        refreshing: Boolean,
        generation: Int,
    ) {
        loadJob?.cancel()
        loadJob =
            viewModelScope.launch {
                mutableState.update { it.copy(refreshing = refreshing, loadingMore = false) }
                val result = repository.load(connectionId, filter)
                if (generation != this@TimelineViewModel.generation) return@launch
                apply(result, replace = true)
            }
    }

    fun loadMore() {
        val current = mutableState.value
        if (!current.hasMore || current.loadingMore || current.refreshing) return
        val gen = generation
        val filter = current.filter
        val from = paging
        val cachedAt = current.cachedAtMs
        mutableState.update { it.copy(loadingMore = true) }
        pagingJob?.cancel()
        pagingJob =
            viewModelScope.launch {
                val result = repository.more(connectionId, filter, from, cachedAt)
                if (gen != generation) return@launch
                apply(result, replace = false)
            }
    }

    private fun apply(
        result: TimelineResult,
        replace: Boolean,
    ) {
        when (result) {
            is TimelineResult.Content -> {
                paging = result.state
                val phase =
                    when {
                        result.state.items.isEmpty() -> TimelinePhase.EMPTY
                        else -> TimelinePhase.CONTENT
                    }
                mutableState.update {
                    it.copy(
                        phase = phase,
                        items = result.state.items,
                        hasMore = result.state.hasMore && result.state.loadedOnce,
                        loadingMore = false,
                        refreshing = false,
                        fromCache = result.fromCache,
                        cachedAtMs = result.cachedAtMs,
                    )
                }
            }
            TimelineResult.FeatureDisabled ->
                mutableState.update {
                    it.copy(phase = TimelinePhase.DISABLED, loadingMore = false, refreshing = false, items = emptyList())
                }
            TimelineResult.NotPermitted ->
                mutableState.update {
                    it.copy(phase = TimelinePhase.NOT_PERMITTED, loadingMore = false, refreshing = false, items = emptyList())
                }
            TimelineResult.OfflineEmpty ->
                mutableState.update {
                    it.copy(phase = TimelinePhase.OFFLINE, loadingMore = false, refreshing = false, items = emptyList())
                }
            is TimelineResult.Failed -> {
                if (replace || mutableState.value.items.isEmpty()) {
                    mutableState.update {
                        it.copy(phase = TimelinePhase.ERROR, loadingMore = false, refreshing = false)
                    }
                } else {
                    mutableState.update { it.copy(loadingMore = false, refreshing = false) }
                }
            }
        }
    }

    companion object {
        fun factory(
            repository: TimelineRepository,
            connectionId: String,
        ) = viewModelFactory {
            initializer { TimelineViewModel(repository, connectionId) }
        }
    }
}
