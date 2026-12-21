package io.healthassistant.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.healthassistant.android.R
import io.healthassistant.android.ui.components.DetailSkeleton
import io.healthassistant.android.ui.components.InsightsChart
import io.healthassistant.android.ui.components.SkeletonBox
import io.healthassistant.android.ui.components.formatValue
import io.healthassistant.android.ui.components.relativeTimeMillis
import io.healthassistant.shared.analytics.CgmAgp
import io.healthassistant.shared.analytics.CgmAnalytics
import io.healthassistant.shared.analytics.CgmMetrics
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

/**
 * CGM read-only view. If glucose readings exist, show one day's raw curve and
 * the latest value. The analytics card renders server-computed CGM analytics
 * for the chosen period; it never computes TIR, GMI or hypo-burden on device.
 * An old server or switched-off feature shows no analytics notice and keeps
 * the raw curve.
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
    analytics: CgmAnalyticsUiState = CgmAnalyticsUiState.Unavailable,
    periodDays: Int = GlucoseViewModel.DEFAULT_PERIOD_DAYS,
    onSelectPeriod: (Int) -> Unit = {},
    onRetryAnalytics: () -> Unit = onRetry,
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
                }
            }

            if (state !is GlucoseUiState.Loading) {
                Spacer(Modifier.height(16.dp))
                CgmAnalyticsSection(
                    analytics = analytics,
                    periodDays = periodDays,
                    onSelectPeriod = onSelectPeriod,
                    onRetryAnalytics = onRetryAnalytics,
                )
            }
        }
    }
}

@Composable
private fun CgmAnalyticsSection(
    analytics: CgmAnalyticsUiState,
    periodDays: Int,
    onSelectPeriod: (Int) -> Unit,
    onRetryAnalytics: () -> Unit,
) {
    if (analytics is CgmAnalyticsUiState.Unavailable) return
    Card(Modifier.fillMaxWidth().testTag("cgm_analytics_card")) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text(
                stringResource(R.string.cgm_analytics_title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(10.dp))
            PeriodSelector(periodDays, onSelectPeriod)
            Spacer(Modifier.height(10.dp))
            when (analytics) {
                CgmAnalyticsUiState.Loading -> {
                    Column(Modifier.fillMaxWidth().testTag("cgm_analytics_loading")) {
                        Text(
                            stringResource(R.string.cgm_analytics_loading),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline,
                        )
                        Spacer(Modifier.height(8.dp))
                        SkeletonBox(Modifier.fillMaxWidth().height(16.dp))
                        Spacer(Modifier.height(8.dp))
                        SkeletonBox(Modifier.fillMaxWidth().height(16.dp))
                        Spacer(Modifier.height(8.dp))
                        SkeletonBox(Modifier.fillMaxWidth(0.7f).height(16.dp))
                    }
                }

                CgmAnalyticsUiState.Unavailable -> Unit

                is CgmAnalyticsUiState.Error -> {
                    Column(Modifier.fillMaxWidth().testTag("cgm_analytics_error")) {
                        Text(
                            analytics.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = onRetryAnalytics,
                            modifier = Modifier.testTag("cgm_analytics_retry"),
                        ) { Text(stringResource(R.string.action_retry)) }
                    }
                }

                is CgmAnalyticsUiState.Loaded -> CgmAnalyticsContent(analytics.analytics)
            }
        }
    }
}

@Composable
private fun PeriodSelector(
    periodDays: Int,
    onSelectPeriod: (Int) -> Unit,
) {
    val label = stringResource(R.string.cgm_analytics_period)
    Text(
        label,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.outline,
    )
    Spacer(Modifier.height(4.dp))
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .semantics { contentDescription = label },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        GlucoseViewModel.PERIOD_OPTIONS.forEach { days ->
            FilterChip(
                selected = days == periodDays,
                onClick = { onSelectPeriod(days) },
                label = { Text(stringResource(periodLabelRes(days))) },
                modifier = Modifier.testTag("cgm_period_$days"),
            )
        }
    }
}

private fun periodLabelRes(days: Int): Int =
    when (days) {
        7 -> R.string.cgm_period_7
        30 -> R.string.cgm_period_30
        90 -> R.string.cgm_period_90
        else -> R.string.cgm_period_14
    }

@Composable
private fun CgmAnalyticsContent(analytics: CgmAnalytics) {
    val locale = appLocale()
    val thresholds = analytics.thresholds
    val unit = analytics.unit.ifBlank { thresholds.unit }
    Text(
        stringResource(
            R.string.cgm_thresholds_values,
            thresholdText(thresholds.veryLow, locale),
            thresholdText(thresholds.low, locale),
            thresholdText(thresholds.high, locale),
            thresholdText(thresholds.veryHigh, locale),
            unit,
        ),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.outline,
        modifier = Modifier.testTag("cgm_thresholds"),
    )
    Spacer(Modifier.height(10.dp))
    val metrics = analytics.metrics
    if (metrics == null) {
        Text(
            stringResource(R.string.cgm_analytics_no_data),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.testTag("cgm_analytics_no_data"),
        )
        Spacer(Modifier.height(10.dp))
        DisclaimerText()
        return
    }
    SummaryMetrics(metrics, analytics, unit, locale)
    Spacer(Modifier.height(12.dp))
    BurdenSection(metrics, thresholds, unit, locale)
    Spacer(Modifier.height(12.dp))
    QualitySummary(analytics, locale)
    Spacer(Modifier.height(12.dp))
    AgpSection(analytics, metrics, locale)
    Spacer(Modifier.height(12.dp))
    DisclaimerText()
}

@Composable
private fun SummaryMetrics(
    metrics: CgmMetrics,
    analytics: CgmAnalytics,
    unit: String,
    locale: Locale,
) {
    val thresholds = analytics.thresholds
    MetricRow(
        label = stringResource(R.string.cgm_metric_time_in_range),
        value = percentText(metrics.timeInRange.percent, locale),
        tag = "cgm_metric_tir",
    )
    MetricRow(
        label = stringResource(R.string.cgm_metric_below_low, thresholdText(thresholds.low, locale), unit),
        value = percentText(metrics.timeBelowRange.low.percent, locale),
        tag = "cgm_metric_below_low",
    )
    MetricRow(
        label = stringResource(R.string.cgm_metric_below_very_low, thresholdText(thresholds.veryLow, locale), unit),
        value = percentText(metrics.timeBelowRange.veryLow.percent, locale),
        tag = "cgm_metric_below_very_low",
    )
    MetricRow(
        label = stringResource(R.string.cgm_metric_above_high, thresholdText(thresholds.high, locale), unit),
        value = percentText(metrics.timeAboveRange.high.percent, locale),
        tag = "cgm_metric_above_high",
    )
    MetricRow(
        label = stringResource(R.string.cgm_metric_above_very_high, thresholdText(thresholds.veryHigh, locale), unit),
        value = percentText(metrics.timeAboveRange.veryHigh.percent, locale),
        tag = "cgm_metric_above_very_high",
    )
    MetricRow(
        label = stringResource(R.string.cgm_metric_mean),
        value = "${thresholdText(metrics.meanGlucose, locale)} $unit",
        tag = "cgm_metric_mean",
    )
    val dash = stringResource(R.string.settings_none_dash)
    val cv = metrics.coefficientOfVariationPercent?.let { percentText(it, locale) } ?: dash
    val sd = metrics.standardDeviation?.let { "${thresholdText(it, locale)} $unit" } ?: dash
    MetricRow(
        label = stringResource(R.string.cgm_metric_cv_sd),
        value = stringResource(R.string.cgm_value_cv_sd, cv, sd),
        tag = "cgm_metric_cv_sd",
    )
    MetricRow(
        label = stringResource(R.string.cgm_metric_gmi),
        value = percentText(metrics.gmi.percent, locale),
        tag = "cgm_metric_gmi",
    )
    Text(
        stringResource(
            if (metrics.gmi.reliable) R.string.cgm_gmi_reliable else R.string.cgm_gmi_unreliable,
            metrics.gmi.days,
        ),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.outline,
        modifier = Modifier.testTag("cgm_gmi_reliability"),
    )
    Text(
        stringResource(R.string.cgm_gmi_caveat),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.outline,
        modifier = Modifier.testTag("cgm_gmi_caveat"),
    )
}

@Composable
private fun MetricRow(
    label: String,
    value: String,
    tag: String,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp).testTag(tag),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
            textAlign = TextAlign.End,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

@Composable
private fun BurdenSection(
    metrics: CgmMetrics,
    thresholds: io.healthassistant.shared.analytics.CgmThresholds,
    unit: String,
    locale: Locale,
) {
    Text(
        stringResource(R.string.cgm_burden_title),
        style = MaterialTheme.typography.titleSmall,
    )
    Spacer(Modifier.height(4.dp))
    Text(
        stringResource(
            R.string.cgm_burden_below_very_low,
            thresholdText(thresholds.veryLow, locale),
            unit,
            metrics.burden.hypo.below54.episodes,
        ),
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.testTag("cgm_burden_below54"),
    )
    Text(
        stringResource(
            R.string.cgm_burden_below_low,
            thresholdText(thresholds.low, locale),
            unit,
            metrics.burden.hypo.below70.episodes,
        ),
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.testTag("cgm_burden_below70"),
    )
    Text(
        stringResource(
            R.string.cgm_burden_above_high,
            thresholdText(thresholds.high, locale),
            unit,
            metrics.burden.hyper.above180.episodes,
        ),
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.testTag("cgm_burden_above180"),
    )
    Text(
        stringResource(
            R.string.cgm_burden_above_very_high,
            thresholdText(thresholds.veryHigh, locale),
            unit,
            metrics.burden.hyper.above250.episodes,
        ),
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.testTag("cgm_burden_above250"),
    )
}

@Composable
private fun QualitySummary(
    analytics: CgmAnalytics,
    locale: Locale,
) {
    val quality = analytics.quality
    Column(Modifier.fillMaxWidth().testTag("cgm_quality")) {
        Text(
            stringResource(
                R.string.cgm_data_summary,
                quality.daysWithData,
                quality.daysInWindow,
                percentText(quality.coveragePercent, locale),
            ),
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            stringResource(
                R.string.cgm_data_readings,
                quality.readings,
                quality.skippedReadings,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.outline,
        )
    }
}

@Composable
private fun AgpSection(
    analytics: CgmAnalytics,
    metrics: CgmMetrics,
    locale: Locale,
) {
    Text(
        stringResource(R.string.cgm_agp_title),
        style = MaterialTheme.typography.titleSmall,
    )
    Spacer(Modifier.height(6.dp))
    val agp = analytics.agp
    if (agp.available && agp.bins.any { it.count > 0 && it.p50 != null }) {
        val description =
            stringResource(
                R.string.cgm_agp_description,
                analytics.window.days,
                percentText(metrics.timeInRange.percent, locale),
            )
        CgmAgpChart(agp = agp, description = description)
    } else {
        val headline =
            when (agp.reason) {
                "insufficient_days" -> R.string.cgm_agp_reason_days
                "insufficient_coverage" -> R.string.cgm_agp_reason_coverage
                "no_data" -> R.string.cgm_analytics_no_data
                else -> R.string.cgm_agp_insufficient_title
            }
        Text(
            stringResource(headline),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.testTag("cgm_agp_insufficient"),
        )
        Spacer(Modifier.height(4.dp))
        Text(
            stringResource(
                R.string.cgm_agp_requirements,
                agp.minimumDays,
                percentText(agp.minimumCoveragePercent, locale),
                agp.daysWithData,
                percentText(agp.coveragePercent, locale),
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.outline,
        )
    }
}

@Composable
private fun DisclaimerText() {
    Text(
        stringResource(R.string.cgm_analytics_disclaimer),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.outline,
        modifier = Modifier.testTag("cgm_disclaimer"),
    )
}

@Composable
private fun CgmAgpChart(
    agp: CgmAgp,
    description: String,
) {
    val locale = appLocale()
    val stats = agp.bins.flatMap { listOfNotNull(it.p10, it.p90) }
    val rawMin = stats.minOrNull() ?: 0.0
    val rawMax = stats.maxOrNull() ?: 200.0
    val yMin = max(0.0, floor((rawMin - 10.0) / 10.0) * 10.0)
    val yMax = max(yMin + 10.0, ceil((rawMax + 10.0) / 10.0) * 10.0)
    val outerColor = MaterialTheme.colorScheme.primary
    val innerColor = MaterialTheme.colorScheme.secondary
    val medianColor = MaterialTheme.colorScheme.onSurface
    val axisColor = MaterialTheme.colorScheme.outline
    val hourLabels = listOf(0, 6, 12, 18, 24).map { stringResource(R.string.cgm_agp_hour_label, it) }

    Column(
        Modifier
            .fillMaxWidth()
            .testTag("cgm_agp_chart")
            .semantics(mergeDescendants = true) { contentDescription = description },
    ) {
        Row(Modifier.fillMaxWidth().height(180.dp)) {
            Column(
                Modifier.width(48.dp).fillMaxHeight().padding(vertical = 4.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                Text(thresholdText(yMax, locale), style = MaterialTheme.typography.labelSmall, color = axisColor)
                Text(
                    thresholdText((yMin + yMax) / 2.0, locale),
                    style = MaterialTheme.typography.labelSmall,
                    color = axisColor,
                )
                Text(thresholdText(yMin, locale), style = MaterialTheme.typography.labelSmall, color = axisColor)
            }
            Spacer(Modifier.width(4.dp))
            Canvas(Modifier.weight(1f).fillMaxHeight().padding(vertical = 4.dp)) {
                val width = size.width
                val height = size.height
                val span = (yMax - yMin).coerceAtLeast(1.0)

                fun yOf(value: Double): Float = (height - ((value - yMin) / span * height)).toFloat()
                val medianPath = Path()
                var medianStarted = false
                for (bin in agp.bins) {
                    if (bin.count <= 0) {
                        medianStarted = false
                        continue
                    }
                    val x0 = (bin.startMinute / 1440.0 * width).toFloat()
                    val x1 = (bin.endMinute / 1440.0 * width).toFloat()
                    val binWidth = (x1 - x0).coerceAtLeast(0f)
                    bin.p10?.let { p10 ->
                        bin.p90?.let { p90 ->
                            val top = yOf(p90)
                            val bottom = yOf(p10)
                            drawRect(
                                color = outerColor.copy(alpha = 0.25f),
                                topLeft = Offset(x0, top),
                                size = Size(binWidth, (bottom - top).coerceAtLeast(0f)),
                            )
                        }
                    }
                    bin.p25?.let { p25 ->
                        bin.p75?.let { p75 ->
                            val top = yOf(p75)
                            val bottom = yOf(p25)
                            drawRect(
                                color = innerColor.copy(alpha = 0.45f),
                                topLeft = Offset(x0, top),
                                size = Size(binWidth, (bottom - top).coerceAtLeast(0f)),
                            )
                        }
                    }
                    bin.p50?.let { p50 ->
                        val cx = ((bin.startMinute + bin.endMinute) / 2.0 / 1440.0 * width).toFloat()
                        val cy = yOf(p50)
                        if (medianStarted) medianPath.lineTo(cx, cy) else medianPath.moveTo(cx, cy)
                        medianStarted = true
                    }
                }
                drawPath(
                    path = medianPath,
                    color = medianColor,
                    style = Stroke(width = 2.dp.toPx()),
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 52.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            hourLabels.forEach { label ->
                Text(
                    label,
                    style = MaterialTheme.typography.labelSmall,
                    color = axisColor,
                )
            }
        }
    }
}

internal fun thresholdText(
    value: Double,
    locale: Locale,
): String =
    if (value == value.toLong().toDouble()) {
        value.toLong().toString()
    } else {
        String.format(locale, "%.1f", value)
    }

internal fun percentText(
    value: Double,
    locale: Locale,
): String = "${String.format(locale, "%.1f", value)}%"

private const val DAY_MS = 86_400_000L

@Composable
private fun formatDay(epochMs: Long): String {
    val locale = appLocale()
    return DateFormat.getDateInstance(DateFormat.MEDIUM, locale).format(Date(epochMs))
}
