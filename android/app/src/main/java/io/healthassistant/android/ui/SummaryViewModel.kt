package io.healthassistant.android.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.healthassistant.android.data.SummaryLocalCache
import io.healthassistant.shared.data.SummaryGateway
import io.healthassistant.shared.data.SummaryGatewayResult
import io.healthassistant.shared.data.SummaryStateInputs
import io.healthassistant.shared.data.SummaryStateMachine
import io.healthassistant.shared.data.SummaryUiState
import io.healthassistant.shared.data.SummaryView
import io.healthassistant.shared.data.assembleSummary
import io.healthassistant.shared.sync.MutationQueue
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Owns the visit-summary read: the `POST /summary` call, the local fallback for
 * offline, the outbox count for the partial-sync banner, and the active-patient
 * re-scope. All twelve states are decided by [SummaryStateMachine]; this class
 * only gathers the inputs and keeps the last successful view.
 */
class SummaryViewModel(
    private val gateway: SummaryGateway,
    private val queue: MutationQueue?,
    private val cache: SummaryLocalCache?,
    private val network: () -> Boolean,
    private val connectionId: String,
    private val patientFallback: String?,
    private val lastSyncAtMs: () -> Long?,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val locale: String? = null,
) : ViewModel() {
    private val mutableState = MutableStateFlow<SummaryUiState>(SummaryUiState.Loading)
    val state: StateFlow<SummaryUiState> = mutableState.asStateFlow()

    private var selectedSince: String? = null
    private var lastView: SummaryView? = null
    private var lastSavedAtMs: Long? = null
    private var lastResumeAtMs = nowMs()
    private var loadJob: Job? = null

    init {
        refresh()
    }

    /** Fetch the summary, or serve the saved one when the device is offline. */
    fun refresh() {
        load(updatedAtResume = false)
    }

    /** Re-anchor the document to one visit and reload. */
    fun changeAnchor(since: String?) {
        selectedSince = since?.takeIf { it.isNotBlank() }
        load(updatedAtResume = false)
    }

    /** A connectivity transition: offline shows the fallback, returning online asks first. */
    fun onConnectivityChanged(online: Boolean) {
        if (!online) {
            mutableState.value =
                SummaryStateMachine.reduce(
                    SummaryStateInputs(
                        online = false,
                        result = SummaryGatewayResult.Unavailable(),
                        localPayload = cache?.load()?.payload,
                        localSavedAtMs = cache?.load()?.savedAtMs ?: lastSavedAtMs,
                        patientFallback = patientFallback,
                        nowMs = nowMs(),
                    ),
                )
        } else if (mutableState.value is SummaryUiState.Offline) {
            if (lastView == null) {
                load(updatedAtResume = false)
            } else {
                mutableState.value = SummaryStateMachine.backOnline(lastView)
            }
        }
    }

    /** The reader tapped "Get the full summary" after coming back online. */
    fun getFullSummary() {
        load(updatedAtResume = false)
    }

    /** The active connection changed; never relabel the old patient's content. */
    fun onActivePatientChanged(patientName: String?) {
        loadJob?.cancel()
        loadJob = null
        lastView = null
        mutableState.value = SummaryStateMachine.rescope(patientName ?: patientFallback)
    }

    /** Called by the route when the user returns after a long pause. */
    fun onResume() {
        val now = nowMs()
        if (now - lastResumeAtMs < RESUME_REFETCH_AFTER_MS) return
        lastResumeAtMs = now
        load(updatedAtResume = true)
    }

    private fun load(updatedAtResume: Boolean) {
        loadJob?.cancel()
        loadJob =
            viewModelScope.launch {
                if (!network()) {
                    val cached = cache?.load()
                    mutableState.value =
                        SummaryStateMachine.reduce(
                            SummaryStateInputs(
                                online = false,
                                result = SummaryGatewayResult.Unavailable(),
                                localPayload = cached?.payload,
                                localSavedAtMs = cached?.savedAtMs ?: lastSavedAtMs,
                                patientFallback = patientFallback,
                                nowMs = nowMs(),
                            ),
                        )
                    return@launch
                }

                val previous = lastView
                if (previous == null) mutableState.value = SummaryUiState.Loading

                val at = nowMs()
                val result = gateway.summary(selectedSince, locale)
                if (result is SummaryGatewayResult.Content) {
                    val assembled = assembleSummary(result.payload, patientFallback)
                    val changed = assembled != previous
                    cache?.save(result.payload, at)
                    lastView = assembled
                    lastSavedAtMs = at
                    selectedSince = result.payload.since
                    mutableState.value =
                        SummaryStateMachine.reduce(
                            inputs =
                                SummaryStateInputs(
                                    online = true,
                                    result = result,
                                    outboxUnsent = unsentReadings(),
                                    lastSyncAtMs = lastSyncAtMs(),
                                    nowMs = at,
                                    localPayload = result.payload,
                                    localSavedAtMs = at,
                                    updatedAtResume = updatedAtResume && changed,
                                    patientFallback = patientFallback,
                                ),
                        )
                } else {
                    mutableState.value =
                        SummaryStateMachine.reduce(
                            SummaryStateInputs(
                                online = true,
                                result = result,
                                outboxUnsent = unsentReadings(),
                                lastSyncAtMs = lastSyncAtMs(),
                                nowMs = at,
                                patientFallback = patientFallback,
                            ),
                        )
                }
            }
    }

    private suspend fun unsentReadings(): Int =
        queue
            ?.pending("/sync", limit = 200)
            ?.count { it.method == "POST" }
            ?: 0

    companion object {
        private const val RESUME_REFETCH_AFTER_MS = 10L * 60 * 1000

        fun factory(
            gateway: SummaryGateway,
            queue: MutationQueue?,
            cache: SummaryLocalCache?,
            network: () -> Boolean,
            connectionId: String,
            patientFallback: String?,
            lastSyncAtMs: () -> Long?,
            locale: String?,
        ) = viewModelFactory {
            initializer {
                SummaryViewModel(
                    gateway = gateway,
                    queue = queue,
                    cache = cache,
                    network = network,
                    connectionId = connectionId,
                    patientFallback = patientFallback,
                    lastSyncAtMs = lastSyncAtMs,
                    locale = locale,
                )
            }
        }
    }
}
