package io.healthassistant.shared.data

/** The twelve honest states of the summary screen; no state spins forever. */
sealed interface SummaryUiState {
    data object Loading : SummaryUiState

    data class Loaded(
        val view: SummaryView,
        val updated: Boolean = false,
    ) : SummaryUiState

    data object EmptyHistory : SummaryUiState

    data class PartiallySynced(
        val view: SummaryView,
        val unsentCount: Int,
    ) : SummaryUiState

    data class Stale(
        val view: SummaryView,
        val lastSyncAtMs: Long,
    ) : SummaryUiState

    data class Offline(
        val view: SummaryView?,
        val savedAtMs: Long?,
    ) : SummaryUiState

    data class BackOnline(
        val view: SummaryView?,
    ) : SummaryUiState

    data object FlagOff : SummaryUiState

    data object NotPermitted : SummaryUiState

    data class Error(
        val code: String? = null,
    ) : SummaryUiState

    data class Rescoped(
        val patientName: String? = null,
    ) : SummaryUiState
}

/** Everything the pure reducer needs; the ViewModel supplies it from the bridge + device. */
data class SummaryStateInputs(
    val loading: Boolean = false,
    val online: Boolean = true,
    val result: SummaryGatewayResult? = null,
    val outboxUnsent: Int = 0,
    val lastSyncAtMs: Long? = null,
    val nowMs: Long = 0L,
    val localPayload: SummaryPayload? = null,
    val localSavedAtMs: Long? = null,
    val updatedAtResume: Boolean = false,
    val patientFallback: String? = null,
)

object SummaryStateMachine {
    /** A successful sync older than this is the "may be missing" line. */
    const val STALE_AFTER_MS: Long = 24L * 60 * 60 * 1000

    fun reduce(inputs: SummaryStateInputs): SummaryUiState {
        if (inputs.loading) return SummaryUiState.Loading

        when (val result = inputs.result) {
            SummaryGatewayResult.FeatureDisabled -> return SummaryUiState.FlagOff
            SummaryGatewayResult.NotPermitted -> return SummaryUiState.NotPermitted
            is SummaryGatewayResult.Unavailable -> Unit
            is SummaryGatewayResult.Content -> Unit
            null -> return SummaryUiState.Loading
        }

        if (!inputs.online) {
            return SummaryUiState.Offline(
                view = inputs.localPayload?.let { assembleSummary(it, inputs.patientFallback) },
                savedAtMs = inputs.localSavedAtMs,
            )
        }

        val result = inputs.result
        if (result is SummaryGatewayResult.Unavailable) return SummaryUiState.Error(result.code)
        val payload = (result as SummaryGatewayResult.Content).payload
        val view = assembleSummary(payload, inputs.patientFallback)
        return when {
            inputs.outboxUnsent > 0 -> SummaryUiState.PartiallySynced(view, inputs.outboxUnsent)
            payload.isEmptyHistory() -> SummaryUiState.EmptyHistory
            inputs.lastSyncAtMs != null && inputs.nowMs - inputs.lastSyncAtMs > STALE_AFTER_MS ->
                SummaryUiState.Stale(view, inputs.lastSyncAtMs)
            else -> SummaryUiState.Loaded(view, updated = inputs.updatedAtResume)
        }
    }

    fun backOnline(view: SummaryView?): SummaryUiState = SummaryUiState.BackOnline(view)

    fun rescope(patientName: String?): SummaryUiState = SummaryUiState.Rescoped(patientName)
}
