package io.healthassistant.android.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.healthassistant.android.ui.components.TimePoint
import io.healthassistant.shared.data.ObservationPoint
import io.healthassistant.shared.data.repository.ObservationRepository
import io.healthassistant.shared.data.repository.RefreshOutcome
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

class GlucoseViewModel(
    private val repo: ObservationRepository,
    private val glucoseCode: String,
    private val loadFailedMsg: String,
) : ViewModel() {
    private val _state = MutableStateFlow<GlucoseUiState>(GlucoseUiState.Loading)
    val state: StateFlow<GlucoseUiState> = _state.asStateFlow()

    init {
        load()
    }

    private fun load() {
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

    fun retry() = load()

    companion object {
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
        ) = viewModelFactory {
            initializer { GlucoseViewModel(repo, glucoseCode, loadFailedMsg) }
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
