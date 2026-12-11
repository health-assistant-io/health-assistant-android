package io.healthassistant.shared.data

import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.debounce

/** The settle window for a search-as-you-type field. */
const val SEARCH_DEBOUNCE_MS: Long = 300

/**
 * Collapse a burst of keystrokes to one query: the flow emits only after
 * [windowMs] of quiet, so a four-letter word is one bridge request, not four.
 */
@OptIn(FlowPreview::class)
fun <T> Flow<T>.searchDebounced(windowMs: Long = SEARCH_DEBOUNCE_MS): Flow<T> = debounce(windowMs)
