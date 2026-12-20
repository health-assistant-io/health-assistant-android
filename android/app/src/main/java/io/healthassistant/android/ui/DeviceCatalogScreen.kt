package io.healthassistant.android.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Air
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.MonitorWeight
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Watch
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import io.healthassistant.android.R
import io.healthassistant.android.devices.allowedCompanionStoreUrl
import io.healthassistant.android.devices.filteredAndroidDevices
import io.healthassistant.android.devices.groupedDevicesByCategory
import io.healthassistant.android.ui.components.SkeletonBox
import io.healthassistant.android.ui.components.relativeTimeMillis
import io.healthassistant.shared.devices.CatalogIntegrationOverlay
import io.healthassistant.shared.devices.CompanionApp
import io.healthassistant.shared.devices.Device
import io.healthassistant.shared.devices.DeviceAvailability
import io.healthassistant.shared.devices.DeviceCategory
import io.healthassistant.shared.devices.DevicePlatform
import io.healthassistant.shared.devices.DeviceRoute
import io.healthassistant.shared.devices.DeviceRouteKind
import io.healthassistant.shared.devices.DeviceRouteStatus
import io.healthassistant.shared.healthconnect.HcType

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceCatalogScreen(
    state: DeviceCatalogUiState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onRefreshCatalog: () -> Unit,
    onQueryChange: (String) -> Unit,
    onCategorySelected: (DeviceCategory?) -> Unit,
    onToggleDevice: (String) -> Unit,
    onRequestPermissions: () -> Unit,
    onOpenServer: (() -> Unit)?,
    onOpenStoreLink: (url: String, packageId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.devices_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                        )
                    }
                },
                actions = {
                    if (state.catalogRefreshAvailable) {
                        IconButton(
                            onClick = onRefreshCatalog,
                            enabled = !state.catalogRefreshing,
                            modifier = Modifier.testTag("devices_catalog_refresh"),
                        ) {
                            Icon(
                                Icons.Outlined.Refresh,
                                contentDescription = stringResource(R.string.devices_catalog_refresh),
                            )
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ConnectedAppsSection(
                health = state.health,
                onRequestPermissions = onRequestPermissions,
                onRetry = onRetry,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text(
                stringResource(R.string.devices_catalog_title),
                style = MaterialTheme.typography.titleLarge,
            )
            if (state.catalogRefreshing) {
                Text(
                    stringResource(R.string.devices_catalog_refreshing),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("devices_catalog_refreshing"),
                )
            }
            if (state.catalogStale) {
                Text(
                    stringResource(R.string.devices_catalog_stale),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("devices_catalog_stale"),
                )
            }
            OutlinedTextField(
                value = state.query,
                onValueChange = onQueryChange,
                label = { Text(stringResource(R.string.devices_search_hint)) },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("devices_search"),
            )
            CategoryFilterRow(selected = state.category, onSelected = onCategorySelected)
            CatalogBody(
                state = state,
                onRetry = onRetry,
                onToggleDevice = onToggleDevice,
                onOpenServer = onOpenServer,
                onOpenStoreLink = onOpenStoreLink,
            )
            NotListedHint()
        }
    }
}

@Composable
private fun ConnectedAppsSection(
    health: HealthConnectUiState,
    onRequestPermissions: () -> Unit,
    onRetry: () -> Unit,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.devices_connected_apps_title),
            style = MaterialTheme.typography.titleLarge,
        )
        Text(
            stringResource(R.string.devices_connected_apps_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        when (health) {
            HealthConnectUiState.Loading -> SkeletonBox(Modifier.fillMaxWidth().height(64.dp))
            is HealthConnectUiState.Unavailable -> {
                Text(
                    stringResource(
                        if (health.updateRequired) {
                            R.string.devices_health_update_required
                        } else {
                            R.string.devices_health_unavailable
                        },
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            is HealthConnectUiState.PermissionMissing -> {
                Text(
                    stringResource(R.string.devices_health_permission_missing_title),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    stringResource(R.string.devices_health_permission_missing_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                PermissionsSummary(health.permissions)
                Button(onClick = onRequestPermissions, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.devices_permissions_review))
                }
            }
            is HealthConnectUiState.Error -> {
                Text(
                    stringResource(R.string.devices_connected_apps_error),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                health.permissions?.let { PermissionsSummary(it) }
                OutlinedButton(onClick = onRetry) {
                    Text(stringResource(R.string.action_retry))
                }
            }
            is HealthConnectUiState.Ready -> {
                PermissionsSummary(health.permissions)
                if (health.apps.isEmpty()) {
                    Text(
                        stringResource(R.string.devices_connected_apps_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    health.apps.forEach { app -> ConnectedAppRow(app) }
                }
                Text(
                    stringResource(R.string.devices_connected_apps_scan_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                )
                OutlinedButton(onClick = onRequestPermissions) {
                    Text(stringResource(R.string.devices_permissions_review))
                }
            }
        }
    }
}

@Composable
private fun PermissionsSummary(permissions: HealthPermissionsUi) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(
                R.string.devices_permissions_summary,
                permissions.granted,
                permissions.total,
            ),
            style = MaterialTheme.typography.titleSmall,
        )
        Text(
            stringResource(R.string.devices_permissions_global_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            stringResource(
                if (permissions.historyGranted) {
                    R.string.devices_permissions_history_on
                } else {
                    R.string.devices_permissions_history_off
                },
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val backgroundLabel =
            when {
                !permissions.backgroundSupported -> R.string.devices_permissions_background_not_needed
                permissions.backgroundGranted -> R.string.devices_permissions_background_on
                else -> R.string.devices_permissions_background_off
            }
        Text(
            stringResource(backgroundLabel),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ConnectedAppRow(app: ConnectedAppUi) {
    Card(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (app.icon != null) {
                Image(
                    bitmap = app.icon,
                    contentDescription = null,
                    modifier = Modifier.size(36.dp).clip(CircleShape),
                )
            } else {
                Icon(
                    Icons.Outlined.Apps,
                    contentDescription = null,
                    modifier = Modifier.size(36.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(app.label, style = MaterialTheme.typography.titleSmall)
                Text(
                    recordTypesLabel(app.recordTypes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    stringResource(
                        R.string.devices_app_last_seen,
                        relativeTimeMillis(app.lastSeenMs),
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
        }
    }
}

@Composable
private fun CategoryFilterRow(
    selected: DeviceCategory?,
    onSelected: (DeviceCategory?) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilterChip(
            selected = selected == null,
            onClick = { onSelected(null) },
            label = { Text(stringResource(R.string.devices_filter_all)) },
        )
        DeviceCategory.entries.forEach { category ->
            FilterChip(
                selected = selected == category,
                onClick = { onSelected(category) },
                label = { Text(categoryLabel(category)) },
            )
        }
    }
}

@Composable
private fun CatalogBody(
    state: DeviceCatalogUiState,
    onRetry: () -> Unit,
    onToggleDevice: (String) -> Unit,
    onOpenServer: (() -> Unit)?,
    onOpenStoreLink: (url: String, packageId: String) -> Unit,
) {
    when {
        state.catalogLoading -> SkeletonBox(Modifier.fillMaxWidth().height(140.dp))
        state.catalogError || state.catalog == null -> {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.devices_catalog_error),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                OutlinedButton(onClick = onRetry) {
                    Text(stringResource(R.string.action_retry))
                }
            }
        }
        else -> {
            val devices = filteredAndroidDevices(state.catalog, state.query, state.category)
            if (devices.isEmpty()) {
                Text(
                    stringResource(R.string.devices_no_match),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                groupedDevicesByCategory(devices).forEach { (category, rows) ->
                    Text(
                        categoryLabel(category),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    rows.forEach { device ->
                        DeviceCard(
                            device = device,
                            expanded = state.expandedDeviceId == device.id,
                            serverConnectAvailable = state.serverConnectAvailable,
                            serverConnectBlocked = state.serverConnectBlocked,
                            integrations = state.catalogIntegrations,
                            onToggle = { onToggleDevice(device.id) },
                            onOpenServer = onOpenServer,
                            onOpenStoreLink = onOpenStoreLink,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DeviceCard(
    device: Device,
    expanded: Boolean,
    serverConnectAvailable: Boolean,
    serverConnectBlocked: Boolean,
    integrations: Map<String, CatalogIntegrationOverlay>,
    onToggle: () -> Unit,
    onOpenServer: (() -> Unit)?,
    onOpenStoreLink: (url: String, packageId: String) -> Unit,
) {
    val expandAction = stringResource(if (expanded) R.string.devices_collapse_action else R.string.devices_expand_action)
    val expandState = stringResource(if (expanded) R.string.devices_expanded_state else R.string.devices_collapsed_state)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .testTag("device_row_${device.id}")
                    .clickable(
                        onClickLabel = expandAction,
                        role = Role.Button,
                        onClick = onToggle,
                    ).semantics { stateDescription = expandState }
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    categoryIcon(device.category),
                    contentDescription = null,
                    modifier = Modifier.size(28.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(device.model, style = MaterialTheme.typography.titleSmall)
                    Text(
                        stringResource(
                            R.string.devices_detail_vendor_category,
                            device.vendor,
                            categoryLabel(device.category),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    availabilityLabel(device.availability),
                    style = MaterialTheme.typography.labelSmall,
                    color =
                        if (device.availability == DeviceAvailability.AVAILABLE) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                )
                Icon(
                    if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = expandAction,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (expanded) {
                DeviceDetails(
                    device = device,
                    serverConnectAvailable = serverConnectAvailable,
                    serverConnectBlocked = serverConnectBlocked,
                    integrations = integrations,
                    onOpenServer = onOpenServer,
                    onOpenStoreLink = onOpenStoreLink,
                )
            }
        }
    }
}

@Composable
private fun DeviceDetails(
    device: Device,
    serverConnectAvailable: Boolean,
    serverConnectBlocked: Boolean,
    integrations: Map<String, CatalogIntegrationOverlay>,
    onOpenServer: (() -> Unit)?,
    onOpenStoreLink: (url: String, packageId: String) -> Unit,
) {
    Column(
        Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (device.availability == DeviceAvailability.PLANNED) {
            Text(
                stringResource(R.string.devices_availability_planned_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val routes = device.androidRoutes
        Text(
            stringResource(R.string.devices_routes_title),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        if (routes.isEmpty()) {
            Text(
                stringResource(R.string.devices_no_android_route),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            routes.forEach { route ->
                AndroidRouteBlock(
                    route = route,
                    integration = route.integrationId?.let(integrations::get),
                    serverConnectAvailable = serverConnectAvailable,
                    serverConnectBlocked = serverConnectBlocked,
                    onOpenServer = onOpenServer,
                )
            }
        }
        device.companionApp(DevicePlatform.ANDROID)?.let { companion ->
            CompanionAppBlock(companion = companion, onOpenStoreLink = onOpenStoreLink)
        }
    }
}

@Composable
private fun AndroidRouteBlock(
    route: DeviceRoute,
    integration: CatalogIntegrationOverlay?,
    serverConnectAvailable: Boolean,
    serverConnectBlocked: Boolean,
    onOpenServer: (() -> Unit)?,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                routeKindLabel(route.kind),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            Text(
                routeStatusLabel(route.status),
                style = MaterialTheme.typography.labelMedium,
                color =
                    if (route.status == DeviceRouteStatus.SUPPORTED || route.status == DeviceRouteStatus.VIA_RELAY) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
            )
        }
        when (route.kind) {
            DeviceRouteKind.HEALTH_CONNECT -> {
                Text(
                    stringResource(
                        if (route.status == DeviceRouteStatus.PLANNED) {
                            R.string.devices_route_health_connect_planned
                        } else {
                            R.string.devices_route_health_connect_steps
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            DeviceRouteKind.CLOUD -> {
                CloudRouteDetails(
                    route = route,
                    integration = integration,
                    serverConnectAvailable = serverConnectAvailable,
                    serverConnectBlocked = serverConnectBlocked,
                    onOpenServer = onOpenServer,
                )
            }
            DeviceRouteKind.GADGETBRIDGE -> {
                Text(
                    stringResource(R.string.devices_route_gadgetbridge_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            DeviceRouteKind.APPLE_EXPORT, DeviceRouteKind.HEALTHKIT -> Unit
        }
    }
}

@Composable
private fun CloudRouteDetails(
    route: DeviceRoute,
    integration: CatalogIntegrationOverlay?,
    serverConnectAvailable: Boolean,
    serverConnectBlocked: Boolean,
    onOpenServer: (() -> Unit)?,
) {
    if (integration != null) {
        CatalogIntegrationNotice(integration)
        if (integration.revoked || integration.incompatible) return
    }
    when (route.status) {
        DeviceRouteStatus.SUPPORTED -> {
            Text(
                stringResource(R.string.devices_route_cloud_supported),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            CloudServerAction(route, serverConnectAvailable, serverConnectBlocked, onOpenServer)
        }
        DeviceRouteStatus.PLANNED -> {
            Text(
                stringResource(R.string.devices_route_cloud_planned),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            CloudServerAction(route, serverConnectAvailable, serverConnectBlocked, onOpenServer)
        }
        DeviceRouteStatus.NO_PUBLIC_API -> {
            Text(
                stringResource(R.string.devices_route_cloud_no_api),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        DeviceRouteStatus.VIA_RELAY -> Unit
    }
}

@Composable
private fun CatalogIntegrationNotice(integration: CatalogIntegrationOverlay) {
    val status =
        when {
            integration.revoked -> R.string.devices_route_cloud_revoked
            integration.incompatible -> R.string.devices_route_cloud_incompatible
            integration.installed && integration.enabled -> R.string.devices_route_cloud_connected
            integration.installed -> R.string.devices_route_cloud_installed_disabled
            else -> null
        }
    if (status != null) {
        Text(
            stringResource(status),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (integration.updateAvailable && integration.requiresCoreUpgrade) {
        Text(
            stringResource(R.string.devices_route_cloud_update_requires_core),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun CloudServerAction(
    route: DeviceRoute,
    serverConnectAvailable: Boolean,
    serverConnectBlocked: Boolean,
    onOpenServer: (() -> Unit)?,
) {
    if (route.integrationId == null) return
    if (serverConnectAvailable && onOpenServer != null) {
        Button(onClick = onOpenServer, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.devices_route_cloud_open_server))
        }
    } else {
        Text(
            stringResource(
                if (serverConnectBlocked) {
                    R.string.devices_route_cloud_unverified_origin
                } else {
                    R.string.devices_route_cloud_no_connection
                },
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun CompanionAppBlock(
    companion: CompanionApp,
    onOpenStoreLink: (url: String, packageId: String) -> Unit,
) {
    val allowedUrl = allowedCompanionStoreUrl(companion)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(R.string.devices_companion_title),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            companion.packageId,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (allowedUrl != null) {
            OutlinedButton(onClick = { onOpenStoreLink(allowedUrl, companion.packageId) }) {
                Text(stringResource(R.string.devices_companion_open_store))
            }
        } else {
            Text(
                stringResource(R.string.devices_companion_manual_link),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SelectionContainer {
                Text(companion.storeUrl, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun NotListedHint() {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                stringResource(R.string.devices_not_listed_title),
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                stringResource(R.string.devices_not_listed_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun categoryLabel(category: DeviceCategory): String =
    stringResource(
        when (category) {
            DeviceCategory.WEARABLES -> R.string.devices_category_wearables
            DeviceCategory.RINGS_BANDS -> R.string.devices_category_rings_bands
            DeviceCategory.BLOOD_PRESSURE -> R.string.devices_category_blood_pressure
            DeviceCategory.SCALES_BODY -> R.string.devices_category_scales_body
            DeviceCategory.CGM_GLUCOSE -> R.string.devices_category_cgm_glucose
            DeviceCategory.OXIMETRY_THERMOMETRY -> R.string.devices_category_oximetry_thermometry
        },
    )

private fun categoryIcon(category: DeviceCategory): ImageVector =
    when (category) {
        DeviceCategory.WEARABLES -> Icons.Outlined.Watch
        DeviceCategory.RINGS_BANDS -> Icons.Outlined.Favorite
        DeviceCategory.BLOOD_PRESSURE -> Icons.Outlined.MonitorHeart
        DeviceCategory.SCALES_BODY -> Icons.Outlined.MonitorWeight
        DeviceCategory.CGM_GLUCOSE -> Icons.Outlined.WaterDrop
        DeviceCategory.OXIMETRY_THERMOMETRY -> Icons.Outlined.Air
    }

@Composable
private fun availabilityLabel(availability: DeviceAvailability): String =
    stringResource(
        when (availability) {
            DeviceAvailability.AVAILABLE -> R.string.devices_availability_available
            DeviceAvailability.PLANNED -> R.string.devices_availability_planned
        },
    )

@Composable
private fun recordTypesLabel(types: List<HcType>): String {
    if (types.isEmpty()) return stringResource(R.string.devices_app_types_unknown)
    var label = ""
    for (type in types) {
        if (label.isNotEmpty()) label += ", "
        label += hcTypeLabel(type)
    }
    return label
}

@Composable
private fun hcTypeLabel(type: HcType): String =
    stringResource(
        when (type) {
            HcType.HEART_RATE -> R.string.devices_hc_heart_rate
            HcType.STEPS -> R.string.devices_hc_steps
            HcType.WEIGHT -> R.string.devices_hc_weight
            HcType.OXYGEN_SATURATION -> R.string.devices_hc_oxygen_saturation
            HcType.SLEEP_DURATION -> R.string.devices_hc_sleep_duration
            HcType.BLOOD_PRESSURE_SYS -> R.string.devices_hc_blood_pressure_sys
            HcType.BLOOD_PRESSURE_DIA -> R.string.devices_hc_blood_pressure_dia
            HcType.BLOOD_GLUCOSE -> R.string.devices_hc_blood_glucose
            HcType.BODY_TEMPERATURE -> R.string.devices_hc_body_temperature
            HcType.RESPIRATION_RATE -> R.string.devices_hc_respiration_rate
            HcType.HEIGHT -> R.string.devices_hc_height
            HcType.DISTANCE -> R.string.devices_hc_distance
            HcType.CALORIES -> R.string.devices_hc_calories
            HcType.RESTING_HEART_RATE -> R.string.devices_hc_resting_heart_rate
            HcType.HRV_RMSSD -> R.string.devices_hc_hrv_rmssd
            HcType.VO2_MAX -> R.string.devices_hc_vo2_max
            HcType.SLEEP_STAGE -> R.string.devices_hc_sleep_stage
            HcType.EXERCISE_SESSION -> R.string.devices_hc_exercise_session
            HcType.EXERCISE_DURATION -> R.string.devices_hc_exercise_duration
            HcType.EXERCISE_ENERGY -> R.string.devices_hc_exercise_energy
            HcType.SPEED -> R.string.devices_hc_speed
            HcType.POWER -> R.string.devices_hc_power
            HcType.FLOORS_CLIMBED -> R.string.devices_hc_floors_climbed
            HcType.WHEELCHAIR_PUSHES -> R.string.devices_hc_wheelchair_pushes
            HcType.BODY_FAT -> R.string.devices_hc_body_fat
            HcType.LEAN_MASS -> R.string.devices_hc_lean_mass
            HcType.BONE_MASS -> R.string.devices_hc_bone_mass
            HcType.BASAL_METABOLIC_RATE -> R.string.devices_hc_basal_metabolic_rate
            HcType.NUTRITION_ENERGY -> R.string.devices_hc_nutrition_energy
            HcType.NUTRITION_PROTEIN -> R.string.devices_hc_nutrition_protein
            HcType.NUTRITION_CARBS -> R.string.devices_hc_nutrition_carbs
            HcType.NUTRITION_FAT -> R.string.devices_hc_nutrition_fat
            HcType.HYDRATION -> R.string.devices_hc_hydration
            HcType.MINDFULNESS -> R.string.devices_hc_mindfulness
            HcType.MENSTRUAL_FLOW -> R.string.devices_hc_menstrual_flow
            HcType.MENSTRUAL_PERIOD -> R.string.devices_hc_menstrual_period
        },
    )

@Composable
private fun routeKindLabel(kind: DeviceRouteKind): String =
    when (kind) {
        DeviceRouteKind.HEALTH_CONNECT -> stringResource(R.string.settings_health_connect)
        DeviceRouteKind.CLOUD -> stringResource(R.string.devices_route_cloud_title)
        DeviceRouteKind.GADGETBRIDGE -> stringResource(R.string.devices_route_gadgetbridge_title)
        DeviceRouteKind.APPLE_EXPORT, DeviceRouteKind.HEALTHKIT -> ""
    }

@Composable
private fun routeStatusLabel(status: DeviceRouteStatus): String =
    stringResource(
        when (status) {
            DeviceRouteStatus.SUPPORTED -> R.string.devices_route_status_supported
            DeviceRouteStatus.VIA_RELAY -> R.string.devices_route_status_via_relay
            DeviceRouteStatus.PLANNED -> R.string.devices_route_status_planned
            DeviceRouteStatus.NO_PUBLIC_API -> R.string.devices_route_status_no_public_api
        },
    )
