package io.healthassistant.android.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.healthassistant.shared.data.SearchGroup
import io.healthassistant.shared.data.SearchQuery
import io.healthassistant.shared.data.SearchRunResult
import io.healthassistant.shared.data.SearchRunner
import io.healthassistant.shared.data.groupSearchHits
import io.healthassistant.shared.data.searchDebounced
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class SearchPhase { IDLE, TOO_SHORT, LOADING, RESULTS, EMPTY, OFFLINE, DISABLED, NOT_PERMITTED, ERROR }

data class SearchUiState(
    val query: String = "",
    val phase: SearchPhase = SearchPhase.IDLE,
    val groups: List<SearchGroup> = emptyList(),
)

/**
 * One query across the patient's record, debounced by [searchDebounced] and
 * grouped by source. Client-side rules are enforced here through
 * [SearchRunner]: fewer than three characters never reaches the bridge, and no
 * network is a named offline phase instead of an empty result.
 */
class SearchViewModel(
    private val runner: SearchRunner,
) : ViewModel() {
    private val query = MutableStateFlow("")
    private val phase = MutableStateFlow(SearchPhase.IDLE)
    private val groups = MutableStateFlow<List<SearchGroup>>(emptyList())
    private var generation = 0

    val state: StateFlow<SearchUiState> =
        combine(query, phase, groups) { q, p, g ->
            SearchUiState(query = q, phase = p, groups = g)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, SearchUiState())

    init {
        viewModelScope.launch {
            query.searchDebounced().collectLatest { raw ->
                run(raw, gen = ++generation)
            }
        }
    }

    fun onQueryChange(next: String) {
        generation += 1
        query.value = next
        if (next.isBlank()) {
            groups.value = emptyList()
            phase.value = SearchPhase.IDLE
        }
    }

    /**
     * Retry is the same serialised run as a typed query, tagged with a newer
     * generation. A slow retry from an older query therefore cannot overwrite
     * the result of the query typed after it.
     */
    fun retry() {
        val gen = ++generation
        viewModelScope.launch { run(query.value, gen) }
    }

    private suspend fun run(
        raw: String,
        gen: Int,
    ) {
        if (gen != generation) return
        if (SearchQuery.normalized(raw) == null) {
            groups.value = emptyList()
            phase.value = if (raw.isBlank()) SearchPhase.IDLE else SearchPhase.TOO_SHORT
            return
        }
        phase.value = SearchPhase.LOADING
        val result = runner.run(raw)
        if (gen != generation) return
        when (result) {
            is SearchRunResult.Results -> {
                groups.value = groupSearchHits(result.hits)
                phase.value = if (result.hits.isEmpty()) SearchPhase.EMPTY else SearchPhase.RESULTS
            }
            SearchRunResult.TooShort -> {
                groups.value = emptyList()
                phase.value = SearchPhase.TOO_SHORT
            }
            SearchRunResult.Offline -> {
                groups.value = emptyList()
                phase.value = SearchPhase.OFFLINE
            }
            SearchRunResult.FeatureDisabled -> {
                groups.value = emptyList()
                phase.value = SearchPhase.DISABLED
            }
            SearchRunResult.NotPermitted -> {
                groups.value = emptyList()
                phase.value = SearchPhase.NOT_PERMITTED
            }
            SearchRunResult.Failed -> {
                groups.value = emptyList()
                phase.value = SearchPhase.ERROR
            }
        }
    }

    companion object {
        fun factory(runner: SearchRunner) =
            viewModelFactory {
                initializer { SearchViewModel(runner) }
            }
    }
}
