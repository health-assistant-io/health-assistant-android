package io.healthassistant.android.monitoring

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.healthassistant.android.settings.SyncSettings
import io.healthassistant.android.settings.SyncSettingsRepository

/**
 * Thin state owner for the data-quality screen: collects the persisted sync
 * snapshot + settings and builds the pure [DataQualityState]. The availability
 * probe is refreshed by the Sync screen (the only entry point), so this route
 * never invents a state of its own.
 */
@Composable
fun DataQualityRoute(
    repository: SyncMonitorRepository,
    settingsRepository: SyncSettingsRepository,
    onBack: () -> Unit,
) {
    val monitor by repository.monitor.collectAsStateWithLifecycle()
    val settings by settingsRepository.settings.collectAsStateWithLifecycle(initialValue = SyncSettings())
    val state = remember(monitor, settings) { buildDataQuality(monitor, settings) }
    DataQualityScreen(state = state, onBack = onBack)
}
