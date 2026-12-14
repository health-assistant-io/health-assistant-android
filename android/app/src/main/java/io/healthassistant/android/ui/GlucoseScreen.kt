package io.healthassistant.android.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.healthassistant.android.R
import io.healthassistant.android.ui.components.DetailSkeleton
import io.healthassistant.android.ui.components.InsightsChart
import io.healthassistant.android.ui.components.formatValue
import io.healthassistant.android.ui.components.relativeTimeMillis
import java.text.DateFormat
import java.util.Date

/**
 * CGM read-only view. If glucose readings exist, show one day's raw curve and
 * the latest value. It never computes time-in-range, GMI or hypo-burden: the
 * notice says the numbers need server analytics (H5/H12), and the only data on
 * screen is what the server stored.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GlucoseScreen(
    title: String,
    unit: String?,
    state: GlucoseUiState,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    onOpenDataQuality: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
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
            when (val s = state) {
                GlucoseUiState.Loading -> DetailSkeleton(Modifier.fillMaxWidth())

                is GlucoseUiState.Error ->
                    Column(
                        Modifier.fillMaxWidth().padding(vertical = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(s.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.height(12.dp))
                        OutlinedButton(onClick = onRetry) { Text(stringResource(R.string.action_retry)) }
                    }

                is GlucoseUiState.Empty -> {
                    Text(
                        stringResource(
                            if (s.latestReading) R.string.cgm_empty_day else R.string.cgm_empty,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.outline,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.cgm_empty_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline,
                    )
                    onOpenDataQuality?.let { open ->
                        Spacer(Modifier.height(16.dp))
                        OutlinedButton(onClick = open) { Text(stringResource(R.string.data_quality_title)) }
                    }
                }

                is GlucoseUiState.Loaded -> {
                    val curve = glucoseCurve(s.points)
                    val dayLabel = formatDay(s.dayStartMs)
                    Text(
                        stringResource(R.string.cgm_curve_for, dayLabel),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.outline,
                    )
                    Spacer(Modifier.height(8.dp))
                    if (curve.isNotEmpty()) {
                        val lastPoint = s.points.lastOrNull()
                        val referenceRange =
                            lastPoint?.range?.let { range ->
                                val low = range.low
                                val high = range.high
                                if (low != null && high != null && high > low) low..high else null
                            }
                        InsightsChart(
                            points = curve,
                            referenceRange = referenceRange,
                            windowMs = DAY_MS,
                            unit = lastPoint?.normalizedUnit ?: unit,
                            name = title,
                            rangeLabel = stringResource(R.string.cgm_daily_curve),
                            anchorMs = s.dayStartMs + DAY_MS,
                            modifier = Modifier.fillMaxWidth().testTag("glucose_chart"),
                        )
                        Spacer(Modifier.height(12.dp))
                        s.latest?.let { latest ->
                            val value = latest.chartValue
                            if (value != null) {
                                val epoch = latest.effectiveDatetime?.let(::parseEpochMs)
                                val relative = if (epoch != null) relativeTimeMillis(epoch) else ""
                                Text(
                                    stringResource(
                                        R.string.cgm_latest,
                                        formatValue(value),
                                        latest.normalizedUnit ?: unit.orEmpty(),
                                        relative,
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                    } else {
                        Text(
                            stringResource(R.string.cgm_empty_day),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.outline,
                        )
                    }

                    Spacer(Modifier.height(16.dp))
                    Card(Modifier.fillMaxWidth().testTag("cgm_tir_notice")) {
                        Column(Modifier.fillMaxWidth().padding(16.dp)) {
                            Text(
                                stringResource(R.string.cgm_tir_notice_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                stringResource(R.string.cgm_tir_notice_body),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.outline,
                            )
                        }
                    }
                }
            }
        }
    }
}

private const val DAY_MS = 86_400_000L

@Composable
private fun formatDay(epochMs: Long): String {
    val locale = appLocale()
    return DateFormat.getDateInstance(DateFormat.MEDIUM, locale).format(Date(epochMs))
}
