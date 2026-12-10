package io.healthassistant.android.work

import android.content.Context
import android.util.Log
import io.healthassistant.android.data.CapabilitySyncState
import io.healthassistant.android.data.CredentialStore
import io.healthassistant.android.data.MedicationReminderRepository
import io.healthassistant.android.data.PushDeviceStore
import io.healthassistant.bridge.BridgeClient
import io.healthassistant.shared.push.PushHandshake
import org.unifiedpush.android.connector.UnifiedPush

/**
 * Phase I — kicks off UnifiedPush registration when a connection is active.
 * `UnifiedPush.register` asks the OS for the user's chosen distributor; the
 * distributor (an app like ntfy/Gotify) then broadcasts the endpoint back to
 * [MobilePushReceiver.onNewEndpoint], which registers it with the bridge.
 *
 * Idempotent: re-registering the same instance just refreshes the endpoint. If
 * no distributor is installed, the user is prompted to pick one (UnifiedPush's
 * default UX); if they decline, [MobilePushReceiver.onRegistrationFailed] fires
 * and the app keeps working without push. FCM is a separate build flavor (not
 * in this APK).
 */
object PushRegistration {
    private const val INSTANCE = "health-assistant"
    private const val TAG = "HAMobilePush"

    /** Ask the distributor for an endpoint (no-op until the user picks one). */
    fun register(context: Context) {
        runCatching {
            UnifiedPush.register(context, INSTANCE, "", "")
        }
    }

    /** Drop the endpoint (on disconnect / connection removal). */
    fun unregister(context: Context) {
        runCatching { UnifiedPush.unregister(context, INSTANCE) }
    }

    /**
     * W2.1 — report the current `reminders_enabled` capability for the already
     * registered endpoint (the server may require it before suppressing its own
     * medication reminders). Returns false when the refresh could not reach the
     * server so the caller can schedule a retry. A no-op when this install has
     * no endpoint yet: the next registration carries the value.
     */
    suspend fun refreshCapabilities(context: Context): Boolean {
        val store = PushDeviceStore(context)
        val endpoint =
            store.endpoint() ?: run {
                CapabilitySyncState(context).clear()
                return true
            }
        val credential = CredentialStore(context).load() ?: return true
        val client =
            BridgeClient(
                baseUrl = credential.baseUrl,
                integrationId = credential.integrationId,
                apiSecret = credential.apiSecret,
            )
        val body =
            PushHandshake.registrationBody(
                deviceId = store.deviceId(),
                platform = "unifiedpush",
                endpointUrl = endpoint,
                appVersion = null,
                remindersEnabled = MedicationReminderRepository(context).currentPrefs().enabled,
            )
        val ok = runCatching { client.requestText("POST", "/notifications/register-device", body) }.isSuccess
        val state = CapabilitySyncState(context)
        if (ok) {
            state.clear()
        } else {
            state.markFailed()
            Log.w(TAG, "capability refresh failed; retry scheduled")
        }
        return ok
    }
}
