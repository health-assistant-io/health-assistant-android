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

    val state: StateFlow<SearchUiState> =
        combine(query, phase, groups) { q, p, g ->
            SearchUiState(query = q, phase = p, groups = g)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, SearchUiState())

    init {
        viewModelScope.launch {
            query.searchDebounced().collectLatest { raw -> run(raw) }
        }
    }

    fun onQueryChange(next: String) {
        query.value = next
        if (next.isBlank()) {
            groups.value = emptyList()
            phase.value = SearchPhase.IDLE
        }
    }

    fun retry() {
        viewModelScope.launch { run(query.value) }
    }

    private suspend fun run(raw: String) {
        if (SearchQuery.normalized(raw) == null) {
            groups.value = emptyList()
            phase.value = if (raw.isBlank()) SearchPhase.IDLE else SearchPhase.TOO_SHORT
            return
        }
        phase.value = SearchPhase.LOADING
        when (val result = runner.run(raw)) {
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
