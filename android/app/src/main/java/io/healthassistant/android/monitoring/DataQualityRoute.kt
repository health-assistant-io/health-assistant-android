package io.healthassistant.android.monitoring

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.healthassistant.android.settings.SyncSettings
import io.healthassistant.android.settings.SyncSettingsRepository
import io.healthassistant.android.source.HealthConnectSource
import io.healthassistant.shared.source.HcAvailability

/**
 * Thin state owner for the data-quality screen: probes Health Connect on entry
 * (the screen is reachable from Glucose as well as Sync), collects the
 * persisted snapshot + settings, and builds the pure [DataQualityState].
 */
@Composable
fun DataQualityRoute(
    repository: SyncMonitorRepository,
    settingsRepository: SyncSettingsRepository,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        val availability = HealthConnectSource(context).availability()
        val current =
            repository.monitor.value.sources
                .firstOrNull { it.sourceId == "health_connect" }
        repository.setSourceAvailability(
            "health_connect",
            available = availability == HcAvailability.AVAILABLE,
            permissionsGranted = availability == HcAvailability.AVAILABLE,
            backgroundReadsRequired = current?.backgroundReadsRequired ?: false,
            backgroundReadsGranted = current?.backgroundReadsGranted ?: true,
            availability = availability,
        )
        repository.refresh()
    }
    val monitor by repository.monitor.collectAsStateWithLifecycle()
    val settings by settingsRepository.settings.collectAsStateWithLifecycle(initialValue = SyncSettings())
    val state = remember(monitor, settings) { buildDataQuality(monitor, settings) }
    DataQualityScreen(state = state, onBack = onBack)
}
