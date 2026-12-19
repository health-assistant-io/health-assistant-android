package io.healthassistant.android.ui

import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.healthassistant.android.devices.DeviceCatalogSource
import io.healthassistant.android.devices.DeviceHealthSnapshot
import io.healthassistant.android.devices.DeviceHealthSource
import io.healthassistant.android.settings.HealthConnectPermissions
import io.healthassistant.shared.devices.DEVICE_CATALOG_SCHEMA_VERSION
import io.healthassistant.shared.devices.DeviceCatalog
import io.healthassistant.shared.devices.DeviceCategory
import io.healthassistant.shared.healthconnect.HcType
import io.healthassistant.shared.source.HcAvailability
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface HealthConnectUiState {
    data object Loading : HealthConnectUiState

    data class Unavailable(
        val updateRequired: Boolean,
    ) : HealthConnectUiState

    data class PermissionMissing(
        val permissions: HealthPermissionsUi,
    ) : HealthConnectUiState

    data class Ready(
        val permissions: HealthPermissionsUi,
        val apps: List<ConnectedAppUi>,
    ) : HealthConnectUiState

    data class Error(
        val permissions: HealthPermissionsUi? = null,
    ) : HealthConnectUiState
}

data class HealthPermissionsUi(
    val granted: Int,
    val total: Int,
    val historyGranted: Boolean,
    val backgroundSupported: Boolean,
    val backgroundGranted: Boolean,
)

data class ConnectedAppUi(
    val packageName: String,
    val label: String,
    val icon: ImageBitmap?,
    val recordTypes: List<HcType>,
    val lastSeenMs: Long,
)

data class DeviceCatalogUiState(
    val catalog: DeviceCatalog? = null,
    val catalogLoading: Boolean = true,
    val catalogError: Boolean = false,
    val query: String = "",
    val category: DeviceCategory? = null,
    val expandedDeviceId: String? = null,
    val health: HealthConnectUiState = HealthConnectUiState.Loading,
    val serverConnectAvailable: Boolean = false,
    val serverConnectBlocked: Boolean = false,
)

class DeviceCatalogViewModel(
    private val catalogSource: DeviceCatalogSource,
    private val healthSource: DeviceHealthSource,
    serverConnectAvailable: Boolean = false,
    serverConnectBlocked: Boolean = false,
) : ViewModel() {
    private val mutableState =
        MutableStateFlow(
            DeviceCatalogUiState(
                serverConnectAvailable = serverConnectAvailable,
                serverConnectBlocked = serverConnectBlocked,
            ),
        )
    val state: StateFlow<DeviceCatalogUiState> = mutableState.asStateFlow()

    init {
        loadAll()
    }

    fun retry() = loadAll()

    fun refreshHealth() {
        mutableState.value = mutableState.value.copy(health = HealthConnectUiState.Loading)
        viewModelScope.launch { loadHealth() }
    }

    fun onQueryChange(query: String) {
        mutableState.value = mutableState.value.copy(query = query)
    }

    fun onCategorySelected(category: DeviceCategory?) {
        mutableState.value = mutableState.value.copy(category = category)
    }

    fun onToggleDevice(deviceId: String) {
        val current = mutableState.value.expandedDeviceId
        mutableState.value =
            mutableState.value.copy(expandedDeviceId = if (current == deviceId) null else deviceId)
    }

    private fun loadAll() {
        mutableState.value =
            mutableState.value.copy(
                catalogLoading = true,
                catalogError = false,
                health = HealthConnectUiState.Loading,
            )
        viewModelScope.launch {
            val catalog = runCatching { catalogSource.load() }.getOrNull()
            val usable =
                catalog != null &&
                    catalog.schemaVersion >= DEVICE_CATALOG_SCHEMA_VERSION &&
                    catalog.devices.isNotEmpty()
            mutableState.value =
                mutableState.value.copy(
                    catalog = catalog.takeIf { usable },
                    catalogLoading = false,
                    catalogError = !usable,
                )
            loadHealth()
        }
    }

    private suspend fun loadHealth() {
        val health =
            try {
                mapHealth(healthSource.load())
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                HealthConnectUiState.Error()
            }
        mutableState.value = mutableState.value.copy(health = health)
    }

    private fun mapHealth(snapshot: DeviceHealthSnapshot): HealthConnectUiState {
        val readPermissions = HealthConnectPermissions.typeReadPermissions
        val grantedTypePermissions = snapshot.grantedPermissions.count { it in readPermissions }
        val permissions =
            HealthPermissionsUi(
                granted = grantedTypePermissions,
                total = readPermissions.size,
                historyGranted = HealthConnectPermissions.HISTORY in snapshot.grantedPermissions,
                backgroundSupported = snapshot.backgroundReadsSupported,
                backgroundGranted = HealthConnectPermissions.BACKGROUND_READ in snapshot.grantedPermissions,
            )
        if (snapshot.scanError) return HealthConnectUiState.Error(permissions)
        return when (snapshot.availability) {
            HcAvailability.NO_PROVIDER -> HealthConnectUiState.Unavailable(updateRequired = false)
            HcAvailability.UPDATE_REQUIRED -> HealthConnectUiState.Unavailable(updateRequired = true)
            HcAvailability.PERMISSION_DENIED -> HealthConnectUiState.PermissionMissing(permissions)
            HcAvailability.AVAILABLE ->
                if (grantedTypePermissions == 0) {
                    HealthConnectUiState.PermissionMissing(permissions)
                } else {
                    HealthConnectUiState.Ready(
                        permissions = permissions,
                        apps =
                            snapshot.contributors.map { contributor ->
                                ConnectedAppUi(
                                    packageName = contributor.packageName,
                                    label = contributor.label.ifBlank { contributor.packageName },
                                    icon = contributor.icon,
                                    recordTypes = contributor.recordTypes,
                                    lastSeenMs = contributor.lastSeenMs,
                                )
                            },
                    )
                }
        }
    }

    companion object {
        fun factory(
            catalogSource: DeviceCatalogSource,
            healthSource: DeviceHealthSource,
            serverConnectAvailable: Boolean,
            serverConnectBlocked: Boolean = false,
        ) = viewModelFactory {
            initializer {
                DeviceCatalogViewModel(
                    catalogSource,
                    healthSource,
                    serverConnectAvailable,
                    serverConnectBlocked,
                )
            }
        }
    }
}
