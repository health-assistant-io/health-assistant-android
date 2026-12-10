package io.healthassistant.android.settings

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import io.healthassistant.android.source.HealthConnectSource
import io.healthassistant.android.work.SyncScheduler
import io.healthassistant.shared.healthconnect.HcType
import io.healthassistant.shared.source.HcAvailability
import kotlinx.coroutines.launch

/** The settings state + user-intent callbacks shared by the standalone Sync
 *  settings screen and the Profile tab's embedded settings section (R6).
 *  Collected from [SyncSettingsRepository] once, permission launcher included. */
class SyncSettingsController(
    val settings: SyncSettings,
    val sourceAvailability: HcAvailability,
    val historyPermissionGranted: Boolean,
    /** 0..1 for an in-flight import; null when no import is pending. */
    val historyImportProgress: Float?,
    /** Live `PowerManager` state — never persisted; the system owns it. */
    val batteryOptimizationWhitelisted: Boolean,
    /** Android 15+ has `READ_HEALTH_DATA_IN_BACKGROUND`. */
    val backgroundReadsSupported: Boolean,
    /** Health Connect reports the background-read grant. */
    val backgroundReadsGranted: Boolean,
    /** Enabled types whose runtime permission is currently denied. */
    val deniedTypes: Set<HcType>,
    val onToggleSource: (Boolean) -> Unit,
    val onToggleType: (HcType, Boolean) -> Unit,
    val onRequestTypePermission: (Set<String>) -> Unit,
    val onImportHistory: () -> Unit,
    val onSetInterval: (Int) -> Unit,
    val onRequestBatteryWhitelist: () -> Unit,
    val onSetHistoryWindow: (SyncHistoryWindow) -> Unit,
    val onResetCursors: () -> Unit,
    val onToggleBackgroundReads: (Boolean) -> Unit,
    val onRepairPermissions: () -> Unit,
)

/**
 * Owns the sync-settings flow + Health Connect availability probe + the
 * per-type permission launcher, so [SyncSettingsScreen] and the Profile tab
 * share one wiring. The permission gate:
 *
 * - Toggling a type **on** → [SyncSettingsController.onRequestTypePermission]
 *   optimistically enables the type (checkbox responds instantly) and launches
 *   the Health Connect permission request via
 *   [PermissionController.createRequestPermissionResultContract] (the correct
 *   contract on API 28-33, where HC permissions are managed by the HC app, not
 *   the platform controller). If denied, the type is reverted.
 * - Toggling a type **off** → persisted directly (no permission needed).
 */
@Composable
fun rememberSyncSettingsController(
    repository: SyncSettingsRepository,
    sourceId: String = SyncSettings.SOURCE_HEALTH_CONNECT,
): SyncSettingsController {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val settings by repository.settings.collectAsState(initial = SyncSettings())
    val cursorStates by repository.cursorStates.collectAsState(initial = emptyMap())
    var sourceAvailability by remember { mutableStateOf(HcAvailability.NO_PROVIDER) }
    var grantedPermissions by remember { mutableStateOf(emptySet<String>()) }
    var historyPermissionGranted by remember { mutableStateOf(false) }
    var importAfterGrant by remember { mutableStateOf(false) }
    var pendingType by remember { mutableStateOf<HcType?>(null) }
    var batteryWhitelisted by remember { mutableStateOf(isIgnoringBatteryOptimizations(context)) }
    val backgroundReadsSupported = BackgroundReadPermission.isSupported(Build.VERSION.SDK_INT)

    val batteryWhitelistLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            batteryWhitelisted = isIgnoringBatteryOptimizations(context)
        }

    suspend fun refreshGrants() {
        grantedPermissions =
            runCatching {
                HealthConnectClient
                    .getOrCreate(context)
                    .permissionController
                    .getGrantedPermissions()
            }.getOrDefault(emptySet())
        historyPermissionGranted = HealthConnectPermissions.HISTORY in grantedPermissions
    }

    LaunchedEffect(Unit) {
        sourceAvailability = HealthConnectSource(context).availability()
        refreshGrants()
    }

    val permissionLauncher =
        rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted ->
            val type = pendingType
            pendingType = null
            scope.launch {
                refreshGrants()
                if (type != null && HealthConnectPermissions.forType(type) !in granted) {
                    repository.toggleType(type, false)
                }
            }
        }

    val backgroundPermissionLauncher =
        rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted ->
            scope.launch {
                refreshGrants()
                if (HealthConnectPermissions.BACKGROUND_READ !in granted) {
                    repository.setBackgroundReadsEnabled(false)
                }
            }
        }

    fun startHistoryImport(granted: Boolean) {
        scope.launch {
            val nowMs = System.currentTimeMillis()
            val installMs =
                runCatching {
                    context.packageManager.getPackageInfo(context.packageName, 0).firstInstallTime
                }.getOrDefault(nowMs)
            val coverage = HistoryImport.coverageFor(nowMs, granted, installMs)
            repository.beginHistoryImport(coverage.fromMs)
            repository.resetCursors()
            // APPEND_OR_REPLACE, not KEEP: if a sync pass is in flight it read
            // the settings before this import was queued, so chain a fresh run.
            SyncScheduler.syncContinue(context)
        }
    }

    val historyPermissionLauncher =
        rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted ->
            historyPermissionGranted = HealthConnectPermissions.HISTORY in granted
            if (historyPermissionGranted && importAfterGrant) {
                startHistoryImport(granted = true)
            }
            importAfterGrant = false
            scope.launch { refreshGrants() }
        }

    val historyImportFromMs = settings.historyImportFromMs
    val historyImportCheckpointMs =
        cursorStates
            .filterKeys { it in settings.enabledTypes }
            .values
            .mapNotNull { it.windowMs }
            .minOrNull()
    val historyImportProgress =
        historyImportFromMs?.let { fromMs ->
            BackfillProgress.fraction(fromMs, historyImportCheckpointMs, System.currentTimeMillis())
        }
    val deniedTypes =
        if (sourceAvailability == HcAvailability.AVAILABLE) {
            HealthConnectPermissions.deniedTypes(settings.enabledTypes, grantedPermissions)
        } else {
            emptySet()
        }

    return SyncSettingsController(
        settings = settings,
        sourceAvailability = sourceAvailability,
        historyPermissionGranted = historyPermissionGranted,
        historyImportProgress = historyImportProgress,
        batteryOptimizationWhitelisted = batteryWhitelisted,
        backgroundReadsSupported = backgroundReadsSupported,
        backgroundReadsGranted = HealthConnectPermissions.BACKGROUND_READ in grantedPermissions,
        deniedTypes = deniedTypes,
        onToggleSource = { enabled ->
            scope.launch { repository.setSourceEnabled(sourceId, enabled) }
        },
        onToggleType = { type, enabled ->
            scope.launch { repository.toggleType(type, enabled) }
        },
        onRequestTypePermission = { perms ->
            val type = HcType.entries.firstOrNull { HealthConnectPermissions.forType(it) in perms }
            if (type != null) {
                scope.launch { repository.toggleType(type, true) }
                pendingType = type
                permissionLauncher.launch(perms)
            }
        },
        onImportHistory = {
            when {
                historyPermissionGranted -> startHistoryImport(granted = true)
                !HistoryImport.isSupported(Build.VERSION.SDK_INT) -> startHistoryImport(granted = false)
                else -> {
                    importAfterGrant = true
                    historyPermissionLauncher.launch(setOf(HealthConnectPermissions.HISTORY))
                }
            }
        },
        onSetInterval = { minutes ->
            scope.launch {
                repository.setSyncIntervalMinutes(minutes)
                SyncScheduler.schedulePeriodic(context, minutes)
            }
        },
        onRequestBatteryWhitelist = {
            requestBatteryWhitelistIntent(context)?.let { intent ->
                runCatching { batteryWhitelistLauncher.launch(intent) }
            }
        },
        onSetHistoryWindow = { window ->
            scope.launch { repository.setHistoryWindow(window) }
        },
        onResetCursors = {
            scope.launch { repository.resetCursors() }
        },
        onToggleBackgroundReads = { enabled ->
            scope.launch {
                repository.setBackgroundReadsEnabled(enabled)
                if (enabled &&
                    backgroundReadsSupported &&
                    HealthConnectPermissions.BACKGROUND_READ !in grantedPermissions
                ) {
                    backgroundPermissionLauncher.launch(setOf(HealthConnectPermissions.BACKGROUND_READ))
                }
            }
        },
        onRepairPermissions = {
            val missing = HealthConnectPermissions.missingPermissions(settings.enabledTypes, grantedPermissions)
            if (missing.isNotEmpty()) permissionLauncher.launch(missing)
        },
    )
}

private fun isIgnoringBatteryOptimizations(context: Context): Boolean =
    (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)
        ?.isIgnoringBatteryOptimizations(context.packageName) == true

private fun canResolve(
    context: Context,
    intent: Intent,
): Boolean = context.packageManager.resolveActivity(intent, 0) != null

private fun oemBatterySettingsIntent(context: Context): Intent? {
    val manufacturer = Build.MANUFACTURER.lowercase()
    val components =
        when (manufacturer) {
            "xiaomi" ->
                listOf(
                    ComponentName(
                        "com.miui.securitycenter",
                        "com.miui.permcenter.autostart.AutoStartManagementActivity",
                    ),
                    ComponentName(
                        "com.miui.powerkeeper",
                        "com.miui.powerkeeper.ui.HiddenAppsConfigActivity",
                    ),
                )
            "huawei" ->
                listOf(
                    ComponentName(
                        "com.huawei.systemmanager",
                        "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
                    ),
                )
            "oppo" ->
                listOf(
                    ComponentName(
                        "com.coloros.safecenter",
                        "com.coloros.safecenter.permission.startup.StartupAppListActivity",
                    ),
                )
            "oneplus" ->
                listOf(
                    ComponentName(
                        "com.oneplus.security",
                        "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity",
                    ),
                )
            "vivo" ->
                listOf(
                    ComponentName(
                        "com.vivo.permissionmanager",
                        "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
                    ),
                )
            "samsung" ->
                listOf(
                    ComponentName(
                        "com.samsung.android.lool",
                        "com.samsung.android.sm.ui.battery.BatteryActivity",
                    ),
                )
            else -> emptyList()
        }
    return components
        .map { Intent().setComponent(it) }
        .firstOrNull { canResolve(context, it) }
}

private fun requestBatteryWhitelistIntent(context: Context): Intent? {
    val exemption =
        Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${context.packageName}"),
        )
    val systemSettings = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
    val oemSettings = oemBatterySettingsIntent(context)
    val status =
        BatteryOptimization.decide(
            isIgnoringBatteryOptimizations = isIgnoringBatteryOptimizations(context),
            canRequestExemption = canResolve(context, exemption),
            canOpenSystemSettings = canResolve(context, systemSettings),
            hasOemSettings = oemSettings != null,
        )
    return when (status.action) {
        BatteryOptimization.Action.REQUEST_EXEMPTION -> exemption
        BatteryOptimization.Action.OPEN_SYSTEM_SETTINGS -> systemSettings
        BatteryOptimization.Action.OPEN_OEM_SETTINGS -> oemSettings
        BatteryOptimization.Action.NONE -> null
    }
}
