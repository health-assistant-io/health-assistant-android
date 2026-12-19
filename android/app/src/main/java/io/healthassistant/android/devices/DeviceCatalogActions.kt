package io.healthassistant.android.devices

import android.content.Context
import android.content.Intent
import android.net.Uri
import io.healthassistant.shared.devices.DevicePlatform

/**
 * Android side-effects for the Devices & apps screen. Both actions re-check
 * their target at open time, so a caller cannot launch an arbitrary URL.
 */
object DeviceCatalogActions {
    fun openCompanionStore(
        context: Context,
        url: String,
        packageId: String,
    ) {
        if (!isAllowedCompanionStoreUrl(url, DevicePlatform.ANDROID, packageId)) return
        val intent =
            Intent(Intent.ACTION_VIEW)
                .addCategory(Intent.CATEGORY_BROWSABLE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .setData(Uri.parse(url))
        runCatching { context.startActivity(intent) }
    }
}
