package io.healthassistant.android.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.healthassistant.android.ui.components.TimePoint
import io.healthassistant.shared.analytics.CgmAnalytics
import io.healthassistant.shared.analytics.CgmAnalyticsResult
import io.healthassistant.shared.analytics.CgmAnalyticsUnavailableReason
import io.healthassistant.shared.data.ObservationPoint
import io.healthassistant.shared.data.repository.ObservationRepository
import io.healthassistant.shared.data.repository.RefreshOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

/** The CGM read-only view for one day: the raw curve and the raw latest value.
 *  There is deliberately no TIR/GMI/hypo-burden field — those stay server-side
 *  (H5/H12). */
sealed interface GlucoseUiState {
    data object Loading : GlucoseUiState

    data class Loaded(
        val dayStartMs: Long,
        val points: List<ObservationPoint>,
        val latest: ObservationPoint?,
    ) : GlucoseUiState

    /** [latestReading] tells "no readings at all" apart from "no readings on
     *  this day" without inventing a value. */
    data class Empty(
        val latestReading: Boolean,
    ) : GlucoseUiState

    data class Error(
        val message: String,
    ) : GlucoseUiState
}

/** Server-computed CGM analytics for the selected period, kept independent of
 *  the raw daily curve state so an old core or switched-off flag never blanks
 *  the stored readings. */
sealed interface CgmAnalyticsUiState {
    data object Loading : CgmAnalyticsUiState

    data class Loaded(
        val analytics: CgmAnalytics,
    ) : CgmAnalyticsUiState

    /** Old core, kill-switch off, route absent or transient server trouble: no
     *  error UI, the raw curve stays. */
    data object Unavailable : CgmAnalyticsUiState

    data class Error(
        val message: String,
    ) : CgmAnalyticsUiState
}

class GlucoseViewModel(
    private val repo: ObservationRepository,
    private val glucoseCode: String,
    private val loadFailedMsg: String,
    private val analyticsFetcher: suspend (Int) -> CgmAnalyticsResult =
        { CgmAnalyticsResult.Unavailable(CgmAnalyticsUnavailableReason.FEATURE_DISABLED) },
    private val analyticsErrorMessage: String = "",
) : ViewModel() {
    private val _state = MutableStateFlow<GlucoseUiState>(GlucoseUiState.Loading)
    val state: StateFlow<GlucoseUiState> = _state.asStateFlow()

    private val _analytics = MutableStateFlow<CgmAnalyticsUiState>(CgmAnalyticsUiState.Loading)
    val analytics: StateFlow<CgmAnalyticsUiState> = _analytics.asStateFlow()

    private val _periodDays = MutableStateFlow(DEFAULT_PERIOD_DAYS)
    val periodDays: StateFlow<Int> = _periodDays.asStateFlow()

    private var rawJob: Job? = null
    private var analyticsJob: Job? = null
    private var analyticsGeneration = 0

    init {
        load()
        loadAnalytics()
    }

    private fun load() {
        rawJob?.cancel()
        rawJob =
            viewModelScope.launch {
                _state.value = GlucoseUiState.Loading
                val latest = repo.observeLatestForCode(glucoseCode).first()
                val anchorMs = latest?.effectiveDatetime?.let(::parseEpochMs) ?: System.currentTimeMillis()
                val dayStartMs = startOfLocalDay(anchorMs)
                val dayEndMs = dayStartMs + MILLIS_PER_DAY
                var points = repo.observeSeries(glucoseCode, dayStartMs, dayEndMs).first()
                val outcome = repo.refreshSeries(glucoseCode, iso(dayStartMs), iso(dayEndMs))
                points = repo.observeSeries(glucoseCode, dayStartMs, dayEndMs).first()
                if (points.isEmpty() && outcome == RefreshOutcome.FAILED) {
                    _state.value = GlucoseUiState.Error(loadFailedMsg)
                    return@launch
                }
                if (points.isEmpty()) {
                    _state.value = GlucoseUiState.Empty(latestReading = latest != null)
                } else {
                    _state.value = GlucoseUiState.Loaded(dayStartMs = dayStartMs, points = points, latest = points.lastOrNull())
                }
            }
    }

    private fun loadAnalytics() {
        val generation = ++analyticsGeneration
        analyticsJob?.cancel()
        _analytics.value = CgmAnalyticsUiState.Loading
        val days = _periodDays.value
        analyticsJob =
            viewModelScope.launch {
                val result =
                    try {
                        analyticsFetcher(days)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        CgmAnalyticsResult.Unavailable(CgmAnalyticsUnavailableReason.NETWORK)
                    }
                if (generation != analyticsGeneration) return@launch
                _analytics.value =
                    when (result) {
                        is CgmAnalyticsResult.Loaded -> CgmAnalyticsUiState.Loaded(result.analytics)
                        is CgmAnalyticsResult.Unavailable -> CgmAnalyticsUiState.Unavailable
                        is CgmAnalyticsResult.Malformed -> CgmAnalyticsUiState.Error(analyticsErrorMessage)
                    }
            }
    }

    fun selectPeriod(days: Int) {
        if (days == _periodDays.value || days !in PERIOD_OPTIONS) return
        _periodDays.value = days
        loadAnalytics()
    }

    fun retryAnalytics() = loadAnalytics()

    fun retry() {
        load()
        loadAnalytics()
    }

    companion object {
        val PERIOD_OPTIONS: List<Int> = listOf(7, 14, 30, 90)
        const val DEFAULT_PERIOD_DAYS: Int = 14
        private const val MILLIS_PER_DAY = 86_400_000L

        private fun startOfLocalDay(epochMs: Long): Long {
            val zone = ZoneId.systemDefault()
            return Instant
                .ofEpochMilli(epochMs)
                .atZone(zone)
                .toLocalDate()
                .atStartOfDay(zone)
                .toInstant()
                .toEpochMilli()
        }

        private fun iso(epochMs: Long): String = Instant.ofEpochMilli(epochMs).toString()

        fun factory(
            repo: ObservationRepository,
            glucoseCode: String,
            loadFailedMsg: String,
            analyticsErrorMessage: String = "",
            analyticsFetcher: suspend (Int) -> CgmAnalyticsResult =
                { CgmAnalyticsResult.Unavailable(CgmAnalyticsUnavailableReason.FEATURE_DISABLED) },
        ) = viewModelFactory {
            initializer {
                GlucoseViewModel(repo, glucoseCode, loadFailedMsg, analyticsFetcher, analyticsErrorMessage)
            }
        }
    }
}

/**
 * The only transformation the CGM view applies: parse each stored reading and
 * keep its own value. There is no aggregation, smoothing, TIR, GMI or
 * hypo-burden here — one input point is one plotted point (W1.5, H5/H12).
 */
internal fun glucoseCurve(points: List<ObservationPoint>): List<TimePoint> =
    points
        .mapNotNull { point ->
            val value = point.chartValue
            val epoch = parseEpochMs(point.effectiveDatetime)
            if (value == null || epoch == null) null else TimePoint(epoch, value.toFloat())
        }.sortedBy { it.timeMs }
