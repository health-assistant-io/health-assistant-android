package io.healthassistant.android.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.healthassistant.android.data.CredentialStore
import io.healthassistant.android.data.MutationQueueProvider
import io.healthassistant.android.data.SummaryLocalCache
import io.healthassistant.bridge.BridgeClient
import io.healthassistant.shared.data.BridgeSummaryGateway
import io.healthassistant.shared.data.SummaryUiState
import io.healthassistant.shared.data.repository.ConnectivityProvider
import org.koin.compose.koinInject
import java.util.Locale

/**
 * The stateful summary destination: builds the per-connection VM, applies
 * FLAG_SECURE for the whole screen, and turns an active-patient change into a
 * close-and-notice instead of relabelling the old content.
 */
@Composable
fun SummaryRoute(
    client: BridgeClient,
    patientFallback: String?,
    online: Boolean,
    onBack: () -> Unit,
    onOpenSync: () -> Unit,
    onOpenBiomarker: (String) -> Unit,
    onOpenExam: (String) -> Unit,
    onRescoped: (String?) -> Unit = {},
) {
    val queueProvider: MutationQueueProvider = koinInject()
    val connectivity: ConnectivityProvider = koinInject()
    val credentials: CredentialStore = koinInject()
    val context = LocalContext.current
    val connectionId = client.integrationId
    val queue = remember(connectionId) { queueProvider.forClient(client) }
    val cache = remember(connectionId) { SummaryLocalCache(context, connectionId) }
    val gateway = remember(client) { BridgeSummaryGateway(client) }
    val locale = remember { Locale.getDefault().toLanguageTag() }

    val viewModel: SummaryViewModel =
        viewModel(
            key = connectionId,
            factory =
                SummaryViewModel.factory(
                    gateway = gateway,
                    queue = queue,
                    cache = cache,
                    network = { connectivity.isOnline() },
                    connectionId = connectionId,
                    patientFallback = patientFallback,
                    lastSyncAtMs = { credentials.meta(connectionId).lastSyncedAtMs },
                    locale = locale,
                ),
        )
    val state by viewModel.state.collectAsStateWithLifecycle()

    var previousConnectionId by remember { mutableStateOf(connectionId) }
    LaunchedEffect(connectionId) {
        if (shouldRescope(previousConnectionId, connectionId)) {
            previousConnectionId = connectionId
            viewModel.onActivePatientChanged(patientFallback)
        }
    }
    LaunchedEffect(online) { viewModel.onConnectivityChanged(online) }
    LifecycleResumeEffect(viewModel) {
        viewModel.onResume()
        onPauseOrDispose { }
    }

    SecureDocumentScreen()

    SummaryScreen(
        state = state,
        onBack = onBack,
        onRefresh = viewModel::refresh,
        onPickAnchor = viewModel::changeAnchor,
        onOpenSync = onOpenSync,
        onOpenBiomarker = onOpenBiomarker,
        onOpenExam = onOpenExam,
        onGetFullSummary = viewModel::getFullSummary,
    )

    val current = state
    LaunchedEffect(current) {
        if (current is SummaryUiState.Rescoped) onRescoped(current.patientName)
    }
}

internal fun shouldRescope(
    previousConnectionId: String?,
    connectionId: String,
): Boolean = previousConnectionId != null && previousConnectionId != connectionId
