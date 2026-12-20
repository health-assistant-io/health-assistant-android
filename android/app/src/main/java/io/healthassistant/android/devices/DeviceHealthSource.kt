package io.healthassistant.android.devices

import android.content.Context
import android.os.Build
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import io.healthassistant.android.settings.BackgroundReadPermission
import io.healthassistant.android.settings.HealthConnectPermissions
import io.healthassistant.android.source.CONTRIBUTOR_WINDOW_DAYS
import io.healthassistant.android.source.HealthConnectSource
import io.healthassistant.shared.devices.DeviceCatalog
import io.healthassistant.shared.devices.defaultDeviceCatalog
import io.healthassistant.shared.healthconnect.HcType
import io.healthassistant.shared.source.HcAvailability
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

interface DeviceCatalogSource {
    suspend fun load(): DeviceCatalog
}

interface DeviceHealthSource {
    suspend fun load(): DeviceHealthSnapshot
}

data class DeviceHealthSnapshot(
    val availability: HcAvailability,
    val grantedPermissions: Set<String> = emptySet(),
    val backgroundReadsSupported: Boolean = false,
    val contributors: List<ContributorAppInfo> = emptyList(),
    val scanError: Boolean = false,
)

data class ContributorAppInfo(
    val packageName: String,
    val label: String,
    val icon: ImageBitmap? = null,
    val recordTypes: List<HcType> = emptyList(),
    val lastSeenMs: Long,
)

object DefaultDeviceCatalogSource : DeviceCatalogSource {
    override suspend fun load(): DeviceCatalog = withContext(Dispatchers.Default) { defaultDeviceCatalog() }
}

class AndroidDeviceHealthSource(
    private val context: Context,
    private val healthConnect: HealthConnectSource,
) : DeviceHealthSource {
    override suspend fun load(): DeviceHealthSnapshot =
        withContext(Dispatchers.IO) {
            val availability =
                runCatching { healthConnect.availability() }.getOrDefault(HcAvailability.NO_PROVIDER)
            val backgroundSupported = BackgroundReadPermission.isSupported(Build.VERSION.SDK_INT)
            if (availability == HcAvailability.NO_PROVIDER || availability == HcAvailability.UPDATE_REQUIRED) {
                return@withContext DeviceHealthSnapshot(
                    availability = availability,
                    backgroundReadsSupported = backgroundSupported,
                )
            }
            val granted =
                runCatching { healthConnect.grantedPermissions() }.getOrElse {
                    return@withContext DeviceHealthSnapshot(
                        availability = availability,
                        backgroundReadsSupported = backgroundSupported,
                        scanError = true,
                    )
                }
            val hasAnyReadGrant = granted.any { it in HealthConnectPermissions.typeReadPermissions }
            if (availability != HcAvailability.AVAILABLE || !hasAnyReadGrant) {
                return@withContext DeviceHealthSnapshot(
                    availability =
                        if (availability == HcAvailability.AVAILABLE) {
                            HcAvailability.PERMISSION_DENIED
                        } else {
                            availability
                        },
                    grantedPermissions = granted,
                    backgroundReadsSupported = backgroundSupported,
                )
            }
            val allowedTypes =
                HcType.entries.filterTo(mutableSetOf()) {
                    HealthConnectPermissions.forType(it) in granted
                }
            val nowMs = System.currentTimeMillis()
            val sinceMs = nowMs - CONTRIBUTOR_WINDOW_DAYS * MILLIS_PER_DAY
            val origins =
                runCatching {
                    healthConnect.contributorActivity(sinceMs, nowMs, allowedTypes)
                }.getOrElse {
                    return@withContext DeviceHealthSnapshot(
                        availability = availability,
                        grantedPermissions = granted,
                        backgroundReadsSupported = backgroundSupported,
                        scanError = true,
                    )
                }
            val contributors =
                origins.map { origin ->
                    val identity = resolveIdentity(origin.packageName)
                    ContributorAppInfo(
                        packageName = origin.packageName,
                        label = identity.first,
                        icon = identity.second,
                        recordTypes = origin.types,
                        lastSeenMs = origin.lastSeenMs,
                    )
                }
            DeviceHealthSnapshot(
                availability = availability,
                grantedPermissions = granted,
                backgroundReadsSupported = backgroundSupported,
                contributors = contributors,
            )
        }

    private fun resolveIdentity(packageName: String): Pair<String, ImageBitmap?> {
        val packageManager = context.packageManager
        val appInfo = runCatching { packageManager.getApplicationInfo(packageName, 0) }.getOrNull()
        val label =
            appInfo
                ?.let { info ->
                    runCatching { packageManager.getApplicationLabel(info).toString() }.getOrNull()
                }?.takeIf { it.isNotBlank() }
                ?: packageName
        val icon =
            appInfo?.let { info ->
                runCatching {
                    packageManager.getApplicationIcon(info).toBitmap(ICON_PX, ICON_PX).asImageBitmap()
                }.getOrNull()
            }
        return label to icon
    }

    private companion object {
        const val ICON_PX = 96
        const val MILLIS_PER_DAY = 24L * 60L * 60L * 1000L
    }
}
