package io.healthassistant.android.ui

import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.healthassistant.android.devices.CatalogRefreshOutcome
import io.healthassistant.android.devices.DeviceCatalogRepository
import io.healthassistant.android.devices.DeviceCatalogSource
import io.healthassistant.android.devices.DeviceHealthSnapshot
import io.healthassistant.android.devices.DeviceHealthSource
import io.healthassistant.android.settings.HealthConnectPermissions
import io.healthassistant.shared.devices.CatalogIntegrationOverlay
import io.healthassistant.shared.devices.CatalogUnavailableReason
import io.healthassistant.shared.devices.DEVICE_CATALOG_SCHEMA_VERSION
import io.healthassistant.shared.devices.DeviceCatalog
import io.healthassistant.shared.devices.DeviceCategory
import io.healthassistant.shared.devices.RemoteCatalog
import io.healthassistant.shared.healthconnect.HcType
import io.healthassistant.shared.onboarding.ConnectionCredential
import io.healthassistant.shared.source.HcAvailability
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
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

enum class CatalogOrigin { BUNDLED, CACHED, REMOTE }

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
    val catalogOrigin: CatalogOrigin = CatalogOrigin.BUNDLED,
    val catalogRefreshAvailable: Boolean = false,
    val catalogRefreshing: Boolean = false,
    val catalogStale: Boolean = false,
    val catalogVersion: String? = null,
    val catalogIntegrations: Map<String, CatalogIntegrationOverlay> = emptyMap(),
)

class DeviceCatalogViewModel(
    private val catalogSource: DeviceCatalogSource,
    private val healthSource: DeviceHealthSource,
    serverConnectAvailable: Boolean = false,
    serverConnectBlocked: Boolean = false,
    private val catalogRepository: DeviceCatalogRepository? = null,
    private val credential: ConnectionCredential? = null,
) : ViewModel() {
    private val mutableState =
        MutableStateFlow(
            DeviceCatalogUiState(
                serverConnectAvailable = serverConnectAvailable,
                serverConnectBlocked = serverConnectBlocked,
                catalogRefreshAvailable = catalogRepository != null && credential != null,
            ),
        )
    val state: StateFlow<DeviceCatalogUiState> = mutableState.asStateFlow()
    private var catalogLoadJob: Job? = null
    private var refreshJob: Job? = null

    init {
        loadAll()
    }

    fun retry() {
        if (catalogLoadJob?.isActive == true || refreshJob?.isActive == true) {
            reloadHealth()
            return
        }
        loadAll()
    }

    fun refreshCatalog() {
        if (catalogRepository == null || credential == null) return
        if (mutableState.value.catalogRefreshing) return
        startRefreshIfIdle()
    }

    fun refreshHealth() = reloadHealth()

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
                catalogRefreshAvailable = catalogRepository != null && credential != null,
                catalogRefreshing = catalogRepository != null && credential != null,
                health = HealthConnectUiState.Loading,
            )
        catalogLoadJob = viewModelScope.launch { loadCatalog() }
        viewModelScope.launch { loadHealth() }
    }

    private fun reloadHealth() {
        mutableState.value = mutableState.value.copy(health = HealthConnectUiState.Loading)
        viewModelScope.launch { loadHealth() }
    }

    private fun startRefreshIfIdle(): Boolean {
        if (catalogRepository == null || credential == null) return false
        if (refreshJob?.isActive == true) return false
        refreshJob = viewModelScope.launch { refreshCatalogInternal() }
        return true
    }

    private suspend fun loadCatalog() {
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
                catalogOrigin = CatalogOrigin.BUNDLED,
                catalogStale = false,
                catalogVersion = null,
                catalogIntegrations = emptyMap(),
            )
        val repository = catalogRepository
        val connected = credential
        if (repository == null || connected == null) {
            mutableState.value = mutableState.value.copy(catalogRefreshing = false)
            return
        }
        val cached = runCatching { repository.loadCached(connected) }.getOrNull()
        if (cached != null &&
            cached.catalog.devices.devices
                .isNotEmpty()
        ) {
            applyRemote(
                cached.catalog,
                origin = CatalogOrigin.CACHED,
                stale = repository.isStale(cached.fetchedAtMs),
            )
        }
        startRefreshIfIdle()
    }

    private suspend fun refreshCatalogInternal() {
        val repository = catalogRepository
        val connected = credential
        if (repository == null || connected == null) {
            mutableState.value = mutableState.value.copy(catalogRefreshing = false)
            return
        }
        mutableState.value = mutableState.value.copy(catalogRefreshing = true)
        val outcome =
            try {
                repository.refresh(connected)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                CatalogRefreshOutcome.Unavailable(CatalogUnavailableReason.NETWORK)
            }
        when (outcome) {
            is CatalogRefreshOutcome.Updated -> {
                applyRemote(outcome.catalog, origin = CatalogOrigin.REMOTE, stale = false)
                mutableState.value = mutableState.value.copy(catalogRefreshing = false, catalogError = false)
            }
            is CatalogRefreshOutcome.Unavailable -> {
                val state = mutableState.value
                val showingRemote = state.catalogOrigin != CatalogOrigin.BUNDLED && state.catalog != null
                mutableState.value =
                    state.copy(
                        catalogRefreshing = false,
                        catalogStale = if (showingRemote) true else state.catalogStale,
                    )
            }
        }
    }

    private fun applyRemote(
        remote: RemoteCatalog,
        origin: CatalogOrigin,
        stale: Boolean,
    ) {
        if (remote.devices.devices.isEmpty() || remote.devices.schemaVersion < DEVICE_CATALOG_SCHEMA_VERSION) return
        mutableState.value =
            mutableState.value.copy(
                catalog = remote.devices,
                catalogLoading = false,
                catalogError = false,
                catalogOrigin = origin,
                catalogStale = stale,
                catalogVersion = remote.catalogVersion,
                catalogIntegrations = remote.integrations,
            )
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
            catalogRepository: DeviceCatalogRepository? = null,
            credential: ConnectionCredential? = null,
        ) = viewModelFactory {
            initializer {
                DeviceCatalogViewModel(
                    catalogSource,
                    healthSource,
                    serverConnectAvailable,
                    serverConnectBlocked,
                    catalogRepository,
                    credential,
                )
            }
        }
    }
}
