package io.healthassistant.android.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.healthassistant.android.R
import io.healthassistant.android.data.cache.ObservationDatabase
import io.healthassistant.android.data.cache.RoomCaches
import io.healthassistant.android.data.repository.BridgeObservationGateway
import io.healthassistant.bridge.BridgeClient
import io.healthassistant.shared.data.repository.ConnectivityProvider
import io.healthassistant.shared.data.repository.ObservationRepository
import io.healthassistant.shared.healthconnect.HcType
import org.koin.compose.koinInject

/**
 * Stateful owner of the CGM read-only view. Builds the per-connection
 * observation repository, loads the latest glucose day, and delegates to the
 * pure [GlucoseScreen]. The view only plots stored points; it calculates no
 * clinical metric.
 */
@Composable
fun GlucoseRoute(
    client: BridgeClient,
    onBack: () -> Unit,
    onOpenDataQuality: (() -> Unit)? = null,
) {
    val loadFailedMsg = stringResource(R.string.insights_load_failed)
    val db: ObservationDatabase = koinInject()
    val connectivity: ConnectivityProvider = koinInject()
    val caches = remember(client) { RoomCaches(db, client.integrationId) }
    val repo =
        remember(client) {
            ObservationRepository(caches.observations, BridgeObservationGateway(client), connectivity, caches.meta)
        }
    val type = HcType.BLOOD_GLUCOSE
    val vm: GlucoseViewModel =
        viewModel(
            key = "glucose_${client.integrationId}",
            factory = GlucoseViewModel.factory(repo, type.code, loadFailedMsg),
        )
    val state by vm.state.collectAsStateWithLifecycle()

    GlucoseScreen(
        title = type.display,
        unit = type.defaultUnit,
        state = state,
        onRetry = vm::retry,
        onBack = onBack,
        onOpenDataQuality = onOpenDataQuality,
    )
}
