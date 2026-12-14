package io.healthassistant.android.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.healthassistant.android.R
import io.healthassistant.android.data.AndroidTimelineCache
import io.healthassistant.android.ui.theme.spacing
import io.healthassistant.bridge.BridgeClient
import io.healthassistant.shared.data.BridgeTimelineGateway
import io.healthassistant.shared.data.NetworkStatus
import io.healthassistant.shared.data.TimelineDateRange
import io.healthassistant.shared.data.TimelineItem
import io.healthassistant.shared.data.TimelineRepository
import io.healthassistant.shared.data.TimelineSource
import io.healthassistant.shared.data.repository.ConnectivityProvider
import org.koin.compose.koinInject
import java.text.DateFormat
import java.util.Date

@Composable
fun TimelineRoute(client: BridgeClient) {
    val context = LocalContext.current
    val connectivity: ConnectivityProvider = koinInject()
    val store = remember(client.integrationId) { AndroidTimelineCache.store(context) }
    val repository =
        remember(client, store) {
            TimelineRepository(
                gateway = BridgeTimelineGateway(client),
                cache = store,
                network = NetworkStatus { connectivity.isOnline() },
            )
        }
    val viewModel: TimelineViewModel =
        viewModel(
            key = "timeline-${client.integrationId}",
            factory = TimelineViewModel.factory(repository, client.integrationId),
        )
    val state by viewModel.state.collectAsStateWithLifecycle()

    TimelineScreen(
        state = state,
        onTypes = viewModel::setTypes,
        onDateRange = viewModel::setDateRange,
        onRefresh = viewModel::refresh,
        onLoadMore = viewModel::loadMore,
        onRetry = viewModel::reload,
    )
}

/**
 * The all-time, merged timeline. Pure state + lambdas: type and date chips, a
 * source line on every row, pull-to-refresh, cursor "load more", and named
 * empty / offline / disabled / forbidden / error states.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimelineScreen(
    state: TimelineUiState,
    onTypes: (Set<TimelineSource>) -> Unit = {},
    onDateRange: (TimelineDateRange) -> Unit = {},
    onRefresh: () -> Unit = {},
    onLoadMore: () -> Unit = {},
    onRetry: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.timeline_title)) },
                actions = {
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Outlined.Refresh, contentDescription = stringResource(R.string.timeline_refresh))
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = MaterialTheme.spacing.md),
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.xs),
            ) {
                FilterChip(
                    selected = state.filter.types.isEmpty(),
                    onClick = { onTypes(emptySet()) },
                    label = { Text(stringResource(R.string.timeline_type_all)) },
                )
                TimelineSource.entries.forEach { source ->
                    FilterChip(
                        selected = source in state.filter.types,
                        onClick = {
                            val next = state.filter.types.toMutableSet()
                            if (!next.add(source)) next.remove(source)
                            onTypes(next)
                        },
                        label = { Text(stringResource(source.labelRes())) },
                    )
                }
            }
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = MaterialTheme.spacing.md),
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.xs),
            ) {
                TimelineDateRange.entries.forEach { range ->
                    FilterChip(
                        selected = state.filter.dateRange == range,
                        onClick = { onDateRange(range) },
                        label = { Text(stringResource(range.labelRes())) },
                    )
                }
            }

            PullToRefreshBox(
                isRefreshing = state.refreshing,
                onRefresh = onRefresh,
                modifier = Modifier.fillMaxSize(),
            ) {
                when (state.phase) {
                    TimelinePhase.LOADING ->
                        CenteredMessage { CircularProgressIndicator() }
                    TimelinePhase.DISABLED ->
                        CenteredMessage { Message(stringResource(R.string.timeline_disabled)) }
                    TimelinePhase.NOT_PERMITTED ->
                        CenteredMessage { Message(stringResource(R.string.timeline_not_permitted)) }
                    TimelinePhase.ERROR ->
                        CenteredMessage {
                            Message(stringResource(R.string.timeline_error), retry = onRetry)
                        }
                    TimelinePhase.EMPTY ->
                        CenteredMessage { Message(stringResource(R.string.timeline_empty)) }
                    TimelinePhase.OFFLINE ->
                        if (state.items.isEmpty()) {
                            CenteredMessage {
                                Message(stringResource(R.string.timeline_offline_no_cache), retry = onRetry)
                            }
                        } else {
                            TimelineList(state, onLoadMore)
                        }
                    TimelinePhase.CONTENT -> TimelineList(state, onLoadMore)
                }
            }
        }
    }
}

@Composable
private fun TimelineList(
    state: TimelineUiState,
    onLoadMore: () -> Unit,
) {
    val locale = appLocale()
    val cachedLabel = remember(state.cachedAtMs, locale) { state.cachedAtMs?.let { formatTime(it, locale) } }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = MaterialTheme.spacing.md, vertical = MaterialTheme.spacing.sm),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.xs),
    ) {
        if (state.fromCache && cachedLabel != null) {
            item {
                Text(
                    text = stringResource(R.string.timeline_offline_cached, cachedLabel),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        items(state.items, key = { it.key }) { item -> TimelineRow(item) }
        if (state.hasMore) {
            item {
                TextButton(onClick = onLoadMore, enabled = !state.loadingMore) {
                    if (state.loadingMore) {
                        CircularProgressIndicator(Modifier.size(16.dp))
                    } else {
                        Text(stringResource(R.string.timeline_load_more))
                    }
                }
            }
        }
    }
}

@Composable
private fun TimelineRow(item: TimelineItem) {
    val source = TimelineSource.fromWire(item.type)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(MaterialTheme.spacing.md)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = item.title?.takeIf { it.isNotBlank() } ?: stringResource(R.string.timeline_untitled),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                item.date?.take(10)?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline,
                    )
                }
            }
            item.subtitle?.takeIf { it.isNotBlank() }?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = stringResource(source?.labelRes() ?: R.string.timeline_source_other),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun CenteredMessage(content: @Composable () -> Unit) {
    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(MaterialTheme.spacing.lg),
        contentAlignment = Alignment.TopCenter,
    ) {
        content()
    }
}

@Composable
private fun Message(
    text: String,
    retry: (() -> Unit)? = null,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text = text, style = MaterialTheme.typography.bodyLarge)
        if (retry != null) {
            TextButton(onClick = retry) { Text(stringResource(R.string.timeline_retry)) }
        }
    }
}

private fun formatTime(
    epochMs: Long,
    locale: java.util.Locale,
): String = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale).format(Date(epochMs))

private fun TimelineSource.labelRes(): Int =
    when (this) {
        TimelineSource.OBSERVATION -> R.string.timeline_source_observation
        TimelineSource.EXAMINATION -> R.string.timeline_source_examination
        TimelineSource.DOCUMENT -> R.string.timeline_source_document
        TimelineSource.CLINICAL_EVENT -> R.string.timeline_source_event
        TimelineSource.DOSE -> R.string.timeline_source_dose
    }

private fun TimelineDateRange.labelRes(): Int =
    when (this) {
        TimelineDateRange.ALL -> R.string.timeline_date_all
        TimelineDateRange.LAST_5_YEARS -> R.string.timeline_date_5y
        TimelineDateRange.LAST_YEAR -> R.string.timeline_date_1y
    }
