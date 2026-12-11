package io.healthassistant.android.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.healthassistant.android.R
import io.healthassistant.android.ui.theme.spacing
import io.healthassistant.bridge.BridgeClient
import io.healthassistant.shared.data.BridgeSearchGateway
import io.healthassistant.shared.data.NetworkStatus
import io.healthassistant.shared.data.SearchGroup
import io.healthassistant.shared.data.SearchHint
import io.healthassistant.shared.data.SearchHit
import io.healthassistant.shared.data.SearchQuery
import io.healthassistant.shared.data.SearchRunner
import io.healthassistant.shared.data.SearchSource
import io.healthassistant.shared.data.repository.ConnectivityProvider
import org.koin.compose.koinInject

@Composable
fun SearchRoute(
    client: BridgeClient,
    onBack: () -> Unit,
) {
    val connectivity: ConnectivityProvider = koinInject()
    val runner =
        remember(client, connectivity) {
            SearchRunner(
                gateway = BridgeSearchGateway(client),
                network = NetworkStatus { connectivity.isOnline() },
            )
        }
    val viewModel: SearchViewModel =
        viewModel(
            key = "search-${client.integrationId}",
            factory = SearchViewModel.factory(runner),
        )
    val state by viewModel.state.collectAsStateWithLifecycle()

    SearchScreen(
        state = state,
        onQueryChange = viewModel::onQueryChange,
        onRetry = viewModel::retry,
        onBack = onBack,
    )
}

/**
 * Global search. The field enforces the three-character minimum before a
 * request is made, results are grouped under their record source, and every
 * row is plain text: a hit carries no URL and is never rendered as a link.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    state: SearchUiState,
    onQueryChange: (String) -> Unit = {},
    onRetry: () -> Unit = {},
    onBack: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.search_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            OutlinedTextField(
                value = state.query,
                onValueChange = onQueryChange,
                singleLine = true,
                label = { Text(stringResource(R.string.search_hint)) },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                trailingIcon = {
                    if (state.query.isNotEmpty()) {
                        IconButton(onClick = { onQueryChange("") }) {
                            Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.search_clear))
                        }
                    }
                },
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = MaterialTheme.spacing.md, vertical = MaterialTheme.spacing.sm),
            )

            if (state.query.isNotBlank() && SearchQuery.hint(state.query) == SearchHint.TOO_SHORT) {
                Text(
                    text = stringResource(R.string.search_min_chars),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = MaterialTheme.spacing.md),
                )
            }

            SearchBody(state, onRetry)
        }
    }
}

@Composable
private fun SearchBody(
    state: SearchUiState,
    onRetry: () -> Unit,
) {
    when (state.phase) {
        SearchPhase.IDLE -> SearchMessage(stringResource(R.string.search_prompt))
        SearchPhase.TOO_SHORT -> SearchMessage(stringResource(R.string.search_min_chars))
        SearchPhase.LOADING ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                CircularProgressIndicator(Modifier.padding(MaterialTheme.spacing.lg))
            }
        SearchPhase.EMPTY -> SearchMessage(stringResource(R.string.search_empty, state.query.trim()))
        SearchPhase.OFFLINE -> SearchMessage(stringResource(R.string.search_offline), retry = onRetry)
        SearchPhase.DISABLED -> SearchMessage(stringResource(R.string.search_disabled))
        SearchPhase.NOT_PERMITTED -> SearchMessage(stringResource(R.string.search_not_permitted))
        SearchPhase.ERROR -> SearchMessage(stringResource(R.string.search_error), retry = onRetry)
        SearchPhase.RESULTS -> SearchResults(state.groups)
    }
}

@Composable
private fun SearchResults(groups: List<SearchGroup>) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = MaterialTheme.spacing.md, vertical = MaterialTheme.spacing.sm),
    ) {
        groups.forEach { group ->
            item(key = "group-${group.source.wire}") {
                Text(
                    text = stringResource(group.source.labelRes()),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = MaterialTheme.spacing.md, bottom = MaterialTheme.spacing.xs),
                )
            }
            items(group.hits, key = { "${group.source.wire}-${it.id}" }) { hit ->
                SearchHitRow(hit, stringResource(group.source.labelRes()))
            }
        }
    }
}

@Composable
private fun SearchHitRow(
    hit: SearchHit,
    sourceLabel: String,
) {
    Card(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Column(Modifier.padding(MaterialTheme.spacing.md)) {
            Text(
                text = hit.label?.takeIf { it.isNotBlank() } ?: stringResource(R.string.timeline_untitled),
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            hit.subtitle?.takeIf { it.isNotBlank() }?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            RowMeta(hit.date, sourceLabel)
        }
    }
}

@Composable
private fun RowMeta(
    date: String?,
    sourceLabel: String,
) {
    Text(
        text = listOfNotNull(date?.take(10), sourceLabel).joinToString(" · "),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun SearchMessage(
    text: String,
    retry: (() -> Unit)? = null,
) {
    Column(Modifier.fillMaxWidth().padding(MaterialTheme.spacing.lg)) {
        Text(text = text, style = MaterialTheme.typography.bodyLarge)
        if (retry != null) {
            TextButton(onClick = retry) { Text(stringResource(R.string.timeline_retry)) }
        }
    }
}

private fun SearchSource.labelRes(): Int =
    when (this) {
        SearchSource.PATIENT -> R.string.search_group_patient
        SearchSource.EXAMINATION -> R.string.search_group_examinations
        SearchSource.MEDICATION -> R.string.search_group_medications
        SearchSource.OBSERVATION -> R.string.search_group_biomarkers
        SearchSource.DOCUMENT -> R.string.search_group_documents
        SearchSource.EVENT -> R.string.search_group_events
        SearchSource.ALLERGY -> R.string.search_group_allergies
        SearchSource.VACCINE -> R.string.search_group_vaccines
    }
