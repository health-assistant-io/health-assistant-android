package io.healthassistant.android.monitoring

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.healthassistant.android.R
import io.healthassistant.android.ui.components.relativeTimeMillis
import io.healthassistant.shared.source.HcAvailability
import java.text.DateFormat
import java.util.Date

/**
 * Data quality: per-source coverage, the last sample, visible gaps, and the
 * honest reason a metric is empty. Counters only — no health values, no record
 * names, and no server-supplied strings. The reasons come from the existing
 * W1.1 availability states, W1.3 grants, W1.2 backfill state and the W1.0a
 * `/sync` counters; this screen invents no fifth state.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DataQualityScreen(
    state: DataQualityState,
    onBack: () -> Unit,
    nowMs: Long = System.currentTimeMillis(),
    modifier: Modifier = Modifier,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.data_quality_title)) },
                navigationIcon = { TextButton(onClick = onBack) { Text(stringResource(R.string.action_back)) } },
            )
        },
    ) { padding ->
        Column(
            modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            Text(
                stringResource(R.string.data_quality_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.outline,
            )
            Spacer(Modifier.height(16.dp))
            if (state.sources.isEmpty()) {
                Text(
                    stringResource(R.string.data_quality_no_sources),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
            state.sources.forEach { source ->
                SourceQualityCard(source, nowMs)
                Spacer(Modifier.height(12.dp))
            }
            if (!state.hasAnyData && state.sources.isNotEmpty()) {
                Text(
                    stringResource(R.string.data_quality_no_readings),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
        }
    }
}

@Composable
private fun SourceQualityCard(
    source: SourceQuality,
    nowMs: Long,
) {
    Card(Modifier.fillMaxWidth().testTag("data_quality_source_${source.sourceId}")) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(source.displayName, style = MaterialTheme.typography.titleMedium)
                Text(
                    if (source.kind == SourceKind.HEALTH_CONNECT) {
                        availabilityLabel(source.availability)
                    } else {
                        stringResource(R.string.data_quality_local_source)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color =
                        if (source.kind != SourceKind.HEALTH_CONNECT || source.availability == HcAvailability.AVAILABLE) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                )
            }
            Spacer(Modifier.height(6.dp))
            if (source.kind == SourceKind.HEALTH_CONNECT) {
                CoverageLine(source)
                Spacer(Modifier.height(4.dp))
            }
            Text(
                source.lastSampleAtMs?.let { stringResource(R.string.data_quality_last_sample, relativeTimeMillis(it)) }
                    ?: stringResource(R.string.data_quality_no_sample_yet),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
            )

            Spacer(Modifier.height(12.dp))
            CountersRow(source, nowMs)
            if (source.metrics.isEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.data_quality_source_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
            if (source.rejected > 0 || source.mappingGaps > 0 || source.possibleDuplicates > 0) {
                Spacer(Modifier.height(12.dp))
                HorizontalDivider()
                Spacer(Modifier.height(12.dp))
                Text(
                    stringResource(R.string.data_quality_server_heading),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.semantics { heading() },
                )
                Spacer(Modifier.height(4.dp))
                if (source.mappingGaps > 0) {
                    Text(
                        stringResource(R.string.data_quality_server_unsupported, source.mappingGaps),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (source.rejected > 0) {
                    Text(
                        stringResource(R.string.data_quality_server_rejected, source.rejected),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (source.possibleDuplicates > 0) {
                    Text(
                        stringResource(R.string.data_quality_server_duplicates, source.possibleDuplicates),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }

            val empty = source.metrics.filter { it.emptyReason != null }
            if (empty.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                HorizontalDivider()
                Spacer(Modifier.height(12.dp))
                Text(
                    stringResource(R.string.data_quality_why_heading),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.semantics { heading() },
                )
                empty.forEach { metric ->
                    Spacer(Modifier.height(8.dp))
                    EmptyReasonRow(metric)
                }
            }

            val gaps = source.metrics.filter { it.isGap(nowMs) }
            if (gaps.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                HorizontalDivider()
                Spacer(Modifier.height(12.dp))
                Text(
                    stringResource(R.string.data_quality_gaps_heading),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.semantics { heading() },
                )
                gaps.forEach { metric ->
                    val last = metric.lastSampleAtMs
                    Text(
                        if (last == null) {
                            stringResource(R.string.data_quality_gap_no_sample, metric.type.display)
                        } else {
                            stringResource(R.string.data_quality_gap_days, metric.type.display, relativeTimeMillis(last))
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }

            if (empty.isEmpty() && gaps.isEmpty() && source.emptyCount == 0) {
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.data_quality_no_gaps),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
        }
    }
}

@Composable
private fun CoverageLine(source: SourceQuality) {
    val coverage =
        when {
            source.coveragePendingFromMs != null ->
                stringResource(R.string.data_quality_coverage_importing, formatDate(source.coveragePendingFromMs))
            source.coverageFromMs != null ->
                stringResource(R.string.data_quality_coverage_from, formatDate(source.coverageFromMs))
            else -> stringResource(R.string.data_quality_coverage_install)
        }
    Text(
        coverage,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.outline,
    )
}

@Composable
private fun CountersRow(
    source: SourceQuality,
    nowMs: Long,
) {
    val withData = source.metrics.count { (it.totalSynced ?: 0) > 0 || it.lastSampleAtMs != null }
    val gaps = source.metrics.count { it.isGap(nowMs) }
    Text(
        stringResource(
            R.string.data_quality_counters,
            withData,
            source.emptyCount,
            gaps,
        ),
        style = MaterialTheme.typography.bodyMedium,
    )
}

@Composable
private fun EmptyReasonRow(metric: MetricQuality) {
    val reason = metric.emptyReason ?: return
    val copy = emptyReasonCopy(reason)
    Column(Modifier.fillMaxWidth().testTag("data_quality_reason_${metric.type.name}")) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(metric.type.display, style = MaterialTheme.typography.bodyMedium)
            Text(
                stringResource(copy.titleRes),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Text(
            stringResource(copy.bodyRes),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.outline,
        )
    }
}

@Composable
private fun availabilityLabel(availability: HcAvailability): String =
    when (availability) {
        HcAvailability.NO_PROVIDER -> stringResource(R.string.settings_source_no_provider)
        HcAvailability.UPDATE_REQUIRED -> stringResource(R.string.settings_source_update_required)
        HcAvailability.PERMISSION_DENIED -> stringResource(R.string.settings_source_permission_denied)
        HcAvailability.AVAILABLE -> stringResource(R.string.sync_source_connected)
    }

private fun formatDate(epochMs: Long): String = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(epochMs))
