package io.healthassistant.android.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.healthassistant.android.data.ShareRevokeJournal
import io.healthassistant.android.data.sweepPendingShareRevokes
import io.healthassistant.shared.data.ShareGateway
import io.healthassistant.shared.data.ShareLinkRow
import io.healthassistant.shared.data.ShareListResult
import io.healthassistant.shared.data.ShareRevokeResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface ShareLinksUiState {
    data object Loading : ShareLinksUiState

    data class Loaded(
        val rows: List<ShareLinkRow>,
    ) : ShareLinksUiState

    data object Empty : ShareLinksUiState

    data object Error : ShareLinksUiState

    data object Offline : ShareLinksUiState

    data object FeatureDisabled : ShareLinksUiState

    data object NotPermitted : ShareLinksUiState
}

class ShareLinksViewModel(
    private val gateway: ShareGateway,
    private val network: () -> Boolean,
    private val journal: ShareRevokeJournal,
    private val connectionId: String,
) : ViewModel() {
    private val mutableState = MutableStateFlow<ShareLinksUiState>(ShareLinksUiState.Loading)
    val state: StateFlow<ShareLinksUiState> = mutableState.asStateFlow()

    private val mutableRevoking = MutableStateFlow<String?>(null)
    val revoking: StateFlow<String?> = mutableRevoking.asStateFlow()

    private val mutableOfflineRetry = MutableStateFlow(false)
    val offlineRetry: StateFlow<Boolean> = mutableOfflineRetry.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        if (!network()) {
            mutableState.value = ShareLinksUiState.Offline
            return
        }
        mutableState.value = ShareLinksUiState.Loading
        viewModelScope.launch {
            sweepPendingShareRevokes(gateway, connectionId, journal)
            mutableState.value =
                when (val result = gateway.list()) {
                    is ShareListResult.Rows ->
                        if (result.rows.isEmpty()) {
                            ShareLinksUiState.Empty
                        } else {
                            ShareLinksUiState.Loaded(result.rows)
                        }
                    ShareListResult.FeatureDisabled -> ShareLinksUiState.FeatureDisabled
                    ShareListResult.NotPermitted -> ShareLinksUiState.NotPermitted
                    is ShareListResult.Unavailable -> ShareLinksUiState.Error
                }
        }
    }

    fun revoke(id: String) {
        mutableRevoking.value = id
        viewModelScope.launch {
            when (gateway.revoke(id)) {
                ShareRevokeResult.Revoked, ShareRevokeResult.NotFound -> {
                    journal.clear(connectionId, id)
                    mutableOfflineRetry.value = false
                    mutableState.value =
                        when (val current = mutableState.value) {
                            is ShareLinksUiState.Loaded ->
                                ShareLinksUiState.Loaded(current.rows.map { row -> row.revokedIf(id) })
                            else -> current
                        }
                }
                ShareRevokeResult.FeatureDisabled -> mutableState.value = ShareLinksUiState.FeatureDisabled
                ShareRevokeResult.NotPermitted -> mutableState.value = ShareLinksUiState.NotPermitted
                is ShareRevokeResult.Unavailable -> {
                    journal.record(connectionId, id)
                    mutableOfflineRetry.value = true
                }
            }
            mutableRevoking.value = null
        }
    }

    companion object {
        fun factory(
            gateway: ShareGateway,
            network: () -> Boolean,
            journal: ShareRevokeJournal,
            connectionId: String,
        ) = viewModelFactory {
            initializer { ShareLinksViewModel(gateway, network, journal, connectionId) }
        }
    }
}

private fun ShareLinkRow.revokedIf(id: String): ShareLinkRow = if (this.id == id) copy(status = "revoked") else this
