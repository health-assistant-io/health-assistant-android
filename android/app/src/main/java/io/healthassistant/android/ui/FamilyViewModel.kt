package io.healthassistant.android.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.healthassistant.android.data.GrantItem
import io.healthassistant.android.data.GrantsResult
import io.healthassistant.android.data.GrantsSource
import io.healthassistant.android.data.RevokeResult
import io.healthassistant.shared.data.ServerFeature
import io.healthassistant.shared.data.ServerFeatures
import io.healthassistant.shared.data.isDisabled
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The owner-side access section state for the active patient. */
sealed interface AccessUiState {
    data object Loading : AccessUiState

    /** No client for the active connection — the section is not rendered. */
    data object Hidden : AccessUiState

    /** The bridge's grants flag is off: access is managed in the web app. */
    data object Disabled : AccessUiState

    data class Loaded(
        val grants: List<GrantItem>,
    ) : AccessUiState

    data object Error : AccessUiState
}

enum class RevokeError { FORBIDDEN, FAILED }

data class FamilyAccessState(
    /** The connection this section's state belongs to. Results are applied
     *  only while this still equals the requested connection. */
    val connectionId: String? = null,
    val access: AccessUiState = AccessUiState.Loading,
    val revokingId: String? = null,
    val revokeError: RevokeError? = null,
)

/**
 * Owns the "People with access" section for the **active** connection. The
 * connection list itself needs no server round-trip (it comes from
 * [io.healthassistant.android.data.CredentialStore]); this view model only
 * reads and revokes the active patient's outbound grants. Every read is built
 * for the connection id passed in, so switching the active person scopes the
 * next read to that person — never the previous one.
 */
class FamilyViewModel(
    private val featuresFor: (String) -> ServerFeatures = { ServerFeatures.Unreported },
    private val grantsFor: (String) -> GrantsSource?,
) : ViewModel() {
    private val _state = MutableStateFlow(FamilyAccessState())
    val state: StateFlow<FamilyAccessState> = _state.asStateFlow()

    private var loadJob: Job? = null

    fun loadAccess(connectionId: String?) {
        loadJob?.cancel()
        // Clear the previous patient's grants immediately — never show one
        // patient's access under another while the new read is in flight.
        _state.value = FamilyAccessState(connectionId = connectionId, access = AccessUiState.Loading)
        val requestedId = connectionId
        if (connectionId != null && featuresFor(connectionId).isDisabled(ServerFeature.GRANTS)) {
            _state.value = FamilyAccessState(connectionId = connectionId, access = AccessUiState.Disabled)
            return
        }
        val source =
            connectionId?.let(grantsFor) ?: run {
                _state.value = FamilyAccessState(connectionId = requestedId, access = AccessUiState.Hidden)
                return
            }
        loadJob =
            viewModelScope.launch {
                val access =
                    when (val result = source.list()) {
                        is GrantsResult.Loaded -> AccessUiState.Loaded(result.grants)
                        GrantsResult.FeatureDisabled -> AccessUiState.Disabled
                        is GrantsResult.Failed -> AccessUiState.Error
                    }
                _state.update { current ->
                    if (current.connectionId == requestedId) current.copy(access = access) else current
                }
            }
    }

    fun revoke(
        connectionId: String?,
        grantId: String,
    ) {
        val source = connectionId?.let(grantsFor) ?: return
        val requestedId = connectionId
        // A stale tap from the previous connection's composition is ignored.
        if (_state.value.connectionId != requestedId) return
        _state.update { it.copy(revokingId = grantId, revokeError = null) }
        viewModelScope.launch {
            when (val result = source.revoke(grantId)) {
                RevokeResult.Revoked ->
                    _state.update { current ->
                        if (current.connectionId != requestedId) {
                            current
                        } else {
                            val access = current.access
                            current.copy(
                                revokingId = null,
                                access =
                                    if (access is AccessUiState.Loaded) {
                                        access.copy(grants = access.grants.filterNot { it.id == grantId })
                                    } else {
                                        access
                                    },
                            )
                        }
                    }
                is RevokeResult.Failed ->
                    _state.update { current ->
                        if (current.connectionId != requestedId) {
                            current
                        } else {
                            current.copy(
                                revokingId = null,
                                revokeError = if (result.forbidden) RevokeError.FORBIDDEN else RevokeError.FAILED,
                            )
                        }
                    }
            }
        }
    }

    fun dismissRevokeError() {
        _state.update { it.copy(revokeError = null) }
    }

    companion object {
        fun factory(
            grantsFor: (String) -> GrantsSource?,
            featuresFor: (String) -> ServerFeatures,
        ) = viewModelFactory {
            initializer { FamilyViewModel(featuresFor = featuresFor, grantsFor = grantsFor) }
        }
    }
}
