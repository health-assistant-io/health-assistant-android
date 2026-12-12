package io.healthassistant.android.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.healthassistant.android.data.PreferencesShareRevokeJournal
import io.healthassistant.bridge.BridgeClient
import io.healthassistant.shared.data.BridgeShareGateway
import io.healthassistant.shared.data.repository.ConnectivityProvider
import org.koin.compose.koinInject

@Composable
fun ShareLinksRoute(
    client: BridgeClient,
    patientFallback: String?,
    onBack: () -> Unit,
    onCreateNew: () -> Unit,
) {
    val connectivity: ConnectivityProvider = koinInject()
    val context = LocalContext.current
    val gateway = remember(client) { BridgeShareGateway(client) }
    val revokeJournal = remember(context) { PreferencesShareRevokeJournal(context) }
    val viewModel: ShareLinksViewModel =
        viewModel(
            key = "share-links-${client.integrationId}",
            factory =
                ShareLinksViewModel.factory(
                    gateway = gateway,
                    network = { connectivity.isOnline() },
                    journal = revokeJournal,
                    connectionId = client.integrationId,
                ),
        )
    val state by viewModel.state.collectAsStateWithLifecycle()
    val revoking by viewModel.revoking.collectAsStateWithLifecycle()
    val offlineRetry by viewModel.offlineRetry.collectAsStateWithLifecycle()

    SecureDocumentScreen()

    ShareLinksScreen(
        state = state,
        patientName = patientFallback,
        revokingId = revoking,
        offlineRetry = offlineRetry,
        onBack = onBack,
        onRefresh = viewModel::refresh,
        onRevoke = viewModel::revoke,
        onCreateNew = onCreateNew,
    )
}
