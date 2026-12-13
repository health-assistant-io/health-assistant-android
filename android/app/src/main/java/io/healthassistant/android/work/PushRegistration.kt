package io.healthassistant.android.work

import android.content.Context
import android.util.Log
import io.healthassistant.android.data.CapabilitySyncState
import io.healthassistant.android.data.CredentialStore
import io.healthassistant.android.data.MedicationReminderRepository
import io.healthassistant.android.data.PushDeviceStore
import io.healthassistant.shared.bridge.BridgeClients
import io.healthassistant.shared.onboarding.ConnectionCredential
import io.healthassistant.shared.push.PushHandshake
import kotlinx.datetime.TimeZone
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
     * W2.1 + W2-exit — report the current `reminders_enabled` capability and the
     * device's IANA zone for the **already registered** endpoint. This is the
     * capability heartbeat: it reuses the stored endpoint (the `(user, device)`
     * upsert never creates a second target) and never asks the distributor for a
     * new endpoint, so `onNewEndpoint`/the endpoint handshake are not restarted.
     *
     * If an older server rotates the one-time challenge on every registration,
     * the app completes that same handshake in place with the challenge id from
     * the authenticated response: the endpoint never lapses back to pending and
     * the user is never asked to confirm again. Returns false on any failure so
     * the caller can schedule a retried heartbeat/backoff.
     */
    suspend fun refreshCapabilities(
        context: Context,
        credential: ConnectionCredential? = CredentialStore(context).load(),
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val store = PushDeviceStore(context)
        val endpoint =
            store.endpoint() ?: run {
                CapabilitySyncState(context).clear()
                return true
            }
        if (credential == null) return true
        val client =
            runCatching {
                BridgeClients.create(
                    baseUrl = credential.baseUrl,
                    integrationId = credential.integrationId,
                    apiSecret = credential.apiSecret,
                    allowCleartext = credential.allowCleartext,
                )
            }.getOrNull() ?: return false
        val body =
            PushHandshake.registrationBody(
                deviceId = store.deviceId(),
                platform = "unifiedpush",
                endpointUrl = endpoint,
                appVersion = null,
                remindersEnabled = MedicationReminderRepository(context).currentPrefs().enabled,
                timezone = TimeZone.currentSystemDefault().id,
            )
        val response = runCatching { client.requestText("POST", "/notifications/register-device", body) }
        val ok = response.isSuccess
        if (ok) {
            // Best effort: the challenge push may confirm it concurrently, in
            // which case a second confirm is a harmless 409 — never a failed beat.
            runCatching {
                PushHandshake.pendingChallengeId(response.getOrThrow())?.let { challenge ->
                    client.requestText("POST", "/notifications/confirm-device", PushHandshake.confirmBody(challenge))
                }
            }
        }
        val state = CapabilitySyncState(context)
        if (ok) {
            store.markHeartbeat(nowMs)
            state.clear()
        } else {
            state.markFailed()
            Log.w(TAG, "capability refresh failed; retry scheduled")
        }
        return ok
    }

    /**
     * Run the capability heartbeat only when the stored target is stale (or the
     * install never reported one — an upgrade). A no-op when there is no
     * endpoint/credential yet; the normal registration path carries both.
     */
    suspend fun heartbeatIfStale(
        context: Context,
        nowMs: Long = System.currentTimeMillis(),
        maxAgeMs: Long = CapabilityHeartbeatPolicy.DEFAULT_MAX_AGE_MS,
    ): Boolean {
        val store = PushDeviceStore(context)
        if (!CapabilityHeartbeatPolicy.isDue(store.lastHeartbeatMs(), nowMs, maxAgeMs)) return true
        return refreshCapabilities(context, nowMs = nowMs)
    }
}

/**
 * The freshness rule for the daily capability heartbeat. The server treats an
 * app binding older than its 7-day window as stale and resumes its own
 * medication reminders, which would double-fire with the local ones; a daily
 * beat keeps `last_seen_at` fresh with a comfortable margin.
 */
object CapabilityHeartbeatPolicy {
    const val DEFAULT_MAX_AGE_MS: Long = 24L * 60 * 60 * 1000

    fun isDue(
        lastSeenMs: Long?,
        nowMs: Long,
        maxAgeMs: Long = DEFAULT_MAX_AGE_MS,
    ): Boolean = lastSeenMs == null || nowMs - lastSeenMs > maxAgeMs
}
