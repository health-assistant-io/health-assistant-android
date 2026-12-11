package io.healthassistant.android.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Drops decrypted viewer copies as soon as the device screen locks. */
class ScreenLockPurgeReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent?,
    ) {
        if (intent?.action == Intent.ACTION_SCREEN_OFF) {
            DocumentOpener.purgeViewerCopies(context)
        }
    }
}
