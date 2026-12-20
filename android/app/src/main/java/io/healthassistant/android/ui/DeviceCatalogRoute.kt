package io.healthassistant.android.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.healthassistant.android.devices.DeviceCatalogActions
import io.healthassistant.android.devices.DeviceCatalogRepository
import io.healthassistant.android.devices.DeviceCatalogSource
import io.healthassistant.android.devices.DeviceHealthSource
import io.healthassistant.android.settings.HealthConnectPermissions
import io.healthassistant.android.web.WebAppLauncher
import io.healthassistant.android.web.integrationsWebUrl
import io.healthassistant.shared.onboarding.ConnectionCredential
import org.koin.compose.koinInject

@Composable
fun DeviceCatalogRoute(
    credential: ConnectionCredential?,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val catalogSource: DeviceCatalogSource = koinInject()
    val catalogRepository: DeviceCatalogRepository = koinInject()
    val healthSource: DeviceHealthSource = koinInject()
    val serverUrl =
        remember(credential?.baseUrl, credential?.frontendBaseUrl, credential?.allowCleartext) {
            integrationsWebUrl(
                frontendOrigin = credential?.frontendBaseUrl,
                connectionBaseUrl = credential?.baseUrl,
                allowCleartext = credential?.allowCleartext == true,
            )
        }
    val serverConnectBlocked = credential != null && serverUrl == null
    val vm: DeviceCatalogViewModel =
        viewModel(
            factory =
                DeviceCatalogViewModel.factory(
                    catalogSource = catalogSource,
                    healthSource = healthSource,
                    serverConnectAvailable = serverUrl != null,
                    serverConnectBlocked = serverConnectBlocked,
                    catalogRepository = catalogRepository,
                    credential = credential,
                ),
        )
    val state by vm.state.collectAsStateWithLifecycle()
    val permissionLauncher =
        rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { _ ->
            vm.refreshHealth()
        }
    DeviceCatalogScreen(
        state = state,
        onBack = onBack,
        onRetry = vm::retry,
        onRefreshCatalog = vm::refreshCatalog,
        onQueryChange = vm::onQueryChange,
        onCategorySelected = vm::onCategorySelected,
        onToggleDevice = vm::onToggleDevice,
        onRequestPermissions = {
            runCatching { permissionLauncher.launch(HealthConnectPermissions.onboardingPermissions) }
        },
        onOpenServer =
            serverUrl?.let { url ->
                { WebAppLauncher.launch(context, url) }
            },
        onOpenStoreLink = { url, packageId ->
            DeviceCatalogActions.openCompanionStore(context, url, packageId)
        },
    )
}
