package io.healthassistant.android.monitoring

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.healthassistant.android.BuildConfig
import io.healthassistant.android.R
import io.healthassistant.android.settings.BackfillProgress
import io.healthassistant.android.settings.BackgroundReadPermission
import io.healthassistant.android.settings.BackgroundReadStatus
import io.healthassistant.android.settings.SyncSettings
import io.healthassistant.android.settings.SyncSettingsRepository
import io.healthassistant.android.source.HealthConnectSource
import io.healthassistant.android.work.SyncScheduler
import org.koin.compose.koinInject

/**
 * Stateful owner of the Sync screen (R3; was MonitoringRoute). Thin shim: the
 * [SyncViewModel] (Phase D migration) owns the monitor collection, the HC
 * availability probe, and the "Sync now" / "Couldn't send" / failed-retry /
 * clear-pending actions; this wires the Android touchpoints (HC probe +
 * WorkManager scheduling) into the VM's factory.
 */
@Composable
fun SyncRoute(
    repository: SyncMonitorRepository,
    onBack: () -> Unit,
    onOpenDataQuality: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val vm: SyncViewModel =
        viewModel(
            factory =
                SyncViewModel.factory(
                    repository = repository,
                    probeAvailability = { HealthConnectSource(context).availability() },
                    probeBackgroundReads = {
                        BackgroundReadStatus(
                            required = BackgroundReadPermission.isSupported(Build.VERSION.SDK_INT),
                            granted = HealthConnectSource(context).backgroundReadsPermissionGranted(),
                        )
                    },
                    syncNowTrigger = { SyncScheduler.syncNow(context) },
                ),
        )
    val state by vm.state.collectAsStateWithLifecycle()
    val settingsRepository: SyncSettingsRepository = koinInject()
    val settings by settingsRepository.settings.collectAsStateWithLifecycle(initialValue = SyncSettings())
    val cursorStates by settingsRepository.cursorStates.collectAsStateWithLifecycle(
        initialValue = emptyMap(),
    )
    val historyImportProgress =
        settings.historyImportFromMs?.let { fromMs ->
            val checkpoint =
                cursorStates
                    .filterKeys { it in settings.enabledTypes }
                    .values
                    .mapNotNull { it.windowMs }
                    .minOrNull()
            BackfillProgress.fraction(fromMs, checkpoint, System.currentTimeMillis())
        }
    val diagnosticsEnvironment =
        remember {
            DiagnosticsEnvironment(
                appVersionName = BuildConfig.VERSION_NAME,
                appVersionCode = BuildConfig.VERSION_CODE,
                androidApiLevel = Build.VERSION.SDK_INT,
                buildType = if (BuildConfig.DEBUG) "debug" else "release",
            )
        }

    SyncScreen(
        monitor = state.monitor,
        onSyncNow = vm::syncNow,
        onViewFailed = vm::toggleFailed,
        showFailed = state.showFailed,
        onRetryFailed = vm::retryFailed,
        onRetryAllFailed = vm::retryAllFailed,
        onClearPending = vm::clearPending,
        onBuildDiagnostics = { DiagnosticsBundleBuilder.build(diagnosticsEnvironment, state.monitor) },
        onShareDiagnostics = { shareDiagnostics(context, it) },
        onOpenDataQuality = onOpenDataQuality,
        onDismissOutcome = vm::dismissOutcome,
        onBack = onBack,
        historyCoverageFromMs = settings.historyCoverageFromMs,
        historyImportPending = settings.historyImportFromMs != null,
        historyImportProgress = historyImportProgress,
    )
}

/** Hand the already-previewed bundle to the user's chosen share target. */
private fun shareDiagnostics(
    context: Context,
    text: String,
) {
    val send =
        Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
    context.startActivity(Intent.createChooser(send, context.getString(R.string.sync_diagnostics_chooser)))
}
