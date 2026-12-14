package io.healthassistant.android.work

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.os.LocaleListCompat
import io.healthassistant.android.data.AccessRevocationController
import io.healthassistant.android.data.AccessRevokedPush
import io.healthassistant.android.data.ConnectionNotificationLedger
import io.healthassistant.android.data.CredentialStore
import io.healthassistant.android.data.MedicationReminderRepository
import io.healthassistant.android.data.PushDeviceStore
import io.healthassistant.android.notifications.NotificationCategory
import io.healthassistant.android.notifications.NotificationChannels
import io.healthassistant.android.notifications.PushCopies
import io.healthassistant.bridge.BridgeClient
import io.healthassistant.bridge.BridgeException
import io.healthassistant.shared.bridge.BridgeClients
import io.healthassistant.shared.onboarding.ConnectionCredential
import io.healthassistant.shared.push.PushHandshake
import kotlinx.datetime.TimeZone
import org.koin.core.context.GlobalContext
import org.unifiedpush.android.connector.MessagingReceiver
import org.unifiedpush.android.connector.data.PushEndpoint
import org.unifiedpush.android.connector.data.PushMessage

/**
 * Phase I — the UnifiedPush receiver. The user's chosen distributor app (ntfy,
 * Gotify, …) hands us an endpoint; we register it with the bridge so the
 * backend's notification fan-out (`POST /notifications/register-device`) reaches
 * this install. Incoming pushes are decoded (`{id, type, title, body, payload}`)
 * and posted on the matching channel.
 *
 * Lifecycle (all driven by the distributor via UnifiedPush):
 * - [onNewEndpoint] — persist the endpoint + `register-device` (upsert on
 *   `(user, device)`). Fires on first register + whenever the distributor
 *   rotates the endpoint.
 * - [onMessage] — decode the JSON envelope → notification on the channel for
 *   `type` (medication / examination / clinical_alert / anomaly / general).
 * - [onUnregistered] — the distributor dropped the endpoint → clear + DELETE.
 * - [onRegistrationFailed] — no distributor / user declined → log (the app
 *   keeps working, just without push).
 *
 * The receiver builds its own [BridgeClient] from the saved credential (it runs
 * with no UI). Needs a UnifiedPush distributor installed for real delivery —
 * without one, `UnifiedPush.register` is a no-op and this receiver is never called.
 */
class MobilePushReceiver : MessagingReceiver() {
    override fun onNewEndpoint(
        context: Context,
        endpoint: PushEndpoint,
        instance: String,
    ) {
        Log.i(TAG, "new endpoint from distributor (instance=$instance)")
        val store = PushDeviceStore(context)
        kotlinx.coroutines.runBlocking {
            val url = endpoint.url
            store.saveEndpoint(url)
            registerWithBridge(context, store, url)
        }
    }

    override fun onMessage(
        context: Context,
        message: PushMessage,
        instance: String,
    ) {
        val text = String(message.content, Charsets.UTF_8)
        Log.i(TAG, "push message (${message.content.size} bytes)")
        val challenge = PushHandshake.challengeOf(text)
        if (challenge != null) {
            kotlinx.coroutines.runBlocking { confirmWithBridge(context, challenge) }
            return
        }

        val credentialStore = CredentialStore(context)
        val credential =
            credentialStore.load()
                ?: run {
                    Log.i(TAG, "no active connection; push ignored")
                    return
                }

        if (AccessRevokedPush.isProbeHint(text)) {
            val reportedId = AccessRevokedPush.reportedConnectionId(text)
            val target =
                reportedId?.let { id -> credentialStore.loadAll().firstOrNull { it.integrationId == id } }
                    ?: if (reportedId == null) credential else null
            if (target != null) {
                if (isOnline(context)) {
                    kotlinx.coroutines.runBlocking {
                        runCatching { probeHint(target) }
                            .onFailure { Log.w(TAG, "revocation probe will retry: ${it.javaClass.simpleName}") }
                    }
                } else {
                    AccessRevocationProbeWorker.enqueue(context, target.integrationId)
                }
            }
        }

        if (CredentialStore(context).load() == null) {
            Log.i(TAG, "connection purged; notification not posted")
            return
        }
        PushNotifications.postFromEnvelope(context, text)
    }

    private suspend fun probeHint(credential: ConnectionCredential) {
        val controller = GlobalContext.getOrNull()?.get<AccessRevocationController>() ?: return
        controller.probe(credential)
    }

    private fun isOnline(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        return cm.getNetworkCapabilities(network)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    override fun onUnregistered(
        context: Context,
        instance: String,
    ) {
        Log.i(TAG, "unregistered from distributor (instance=$instance)")
        val store = PushDeviceStore(context)
        kotlinx.coroutines.runBlocking {
            val credential = CredentialStore(context).load()
            val deviceId = store.deviceId()
            if (credential != null) {
                val client =
                    runCatching {
                        BridgeClients.create(
                            baseUrl = credential.baseUrl,
                            integrationId = credential.integrationId,
                            apiSecret = credential.apiSecret,
                            allowCleartext = credential.allowCleartext,
                        )
                    }.getOrNull()
                if (client != null) runCatching { client.unregisterDevice(deviceId) }
            }
            store.clear()
        }
    }

    override fun onRegistrationFailed(
        context: Context,
        reason: org.unifiedpush.android.connector.FailedReason,
        instance: String,
    ) {
        Log.w(TAG, "registration failed: $reason (instance=$instance) — push disabled")
    }

    private suspend fun registerWithBridge(
        context: Context,
        store: PushDeviceStore,
        endpoint: String,
    ) {
        val credential = CredentialStore(context).load() ?: return
        val client =
            runCatching {
                BridgeClients.create(
                    baseUrl = credential.baseUrl,
                    integrationId = credential.integrationId,
                    apiSecret = credential.apiSecret,
                    allowCleartext = credential.allowCleartext,
                )
            }.getOrNull() ?: return
        val body =
            PushHandshake.registrationBody(
                deviceId = store.deviceId(),
                platform = PLATFORM,
                endpointUrl = endpoint,
                appVersion = appVersion(context),
                remindersEnabled = MedicationReminderRepository(context).currentPrefs().enabled,
                timezone = TimeZone.currentSystemDefault().id,
            )
        runCatching { client.requestText("POST", "/notifications/register-device", body) }
            .onFailure { Log.w(TAG, "register-device failed: ${it.message}") }
            .onSuccess { response ->
                if (PushHandshake.pendingChallengeId(response) != null) {
                    Log.i(TAG, "device registration pending endpoint challenge")
                } else {
                    Log.i(TAG, "device registered with bridge")
                }
            }
    }

    private suspend fun confirmWithBridge(
        context: Context,
        challenge: String,
    ) {
        val credential = CredentialStore(context).load() ?: return
        val client =
            runCatching {
                BridgeClients.create(
                    baseUrl = credential.baseUrl,
                    integrationId = credential.integrationId,
                    apiSecret = credential.apiSecret,
                    allowCleartext = credential.allowCleartext,
                )
            }.getOrNull() ?: return
        runCatching { client.requestText("POST", "/notifications/confirm-device", PushHandshake.confirmBody(challenge)) }
            .onFailure { error ->
                // The heartbeat may have confirmed the same one-time challenge
                // in place already; a repeat is a harmless 409, not a failure.
                if ((error as? BridgeException)?.statusCode == 409) {
                    Log.i(TAG, "device endpoint already confirmed")
                } else {
                    Log.w(TAG, "confirm-device failed: ${error.message}")
                }
            }.onSuccess { Log.i(TAG, "device endpoint confirmed") }
    }

    private fun appVersion(context: Context): String =
        runCatching {
            context.packageManager
                .getPackageInfo(context.packageName, 0)
                .versionName
                .orEmpty()
        }.getOrDefault("")

    private companion object {
        const val TAG = "HAMobilePush"
        const val PLATFORM = "unifiedpush"
    }
}

/** Phase I — decodes the backend's push envelope + posts a notification. */
object PushNotifications {
    private const val NOTIF_ID = 3000

    @SuppressLint("MissingPermission")
    fun postFromEnvelope(
        context: Context,
        rawJson: String,
    ) {
        val envelope =
            runCatching { org.json.JSONObject(rawJson) }.getOrNull() ?: run {
                Log.w("HAMobilePush", "push payload not JSON, ignoring")
                return
            }
        val type = envelope.optString("type")
        val serverTitle = envelope.optString("title").ifBlank { "Health Assistant" }
        val serverBody = envelope.optString("body")
        // Render in the app's own language when this kind is known; the server's
        // fixed template stays the fallback so a newer server never loses a push.
        val localized = localizedContext(context)
        val copy = PushCopies.forType(type)
        val title = copy?.let { localized.getString(it.title) } ?: serverTitle
        val body = copy?.let { localized.getString(it.body) } ?: serverBody
        val spec = NotificationChannels.forServerType(type)
        val id = NOTIF_ID + (title.hashCode() and 0x3ff)
        val notif =
            NotificationCompat
                .Builder(context, spec.id)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle(title)
                .setContentText(body)
                .setContentIntent(NotificationChannels.contentIntent(context, spec, id))
                .setAutoCancel(true)
                .setPriority(
                    if (spec.category == NotificationCategory.MEDICATION ||
                        spec.category == NotificationCategory.SECURITY ||
                        spec.category == NotificationCategory.ANOMALY
                    ) {
                        NotificationCompat.PRIORITY_HIGH
                    } else {
                        NotificationCompat.PRIORITY_DEFAULT
                    },
                ).build()
        runCatching { NotificationManagerCompat.from(context).notify(id, notif) }
        ConnectionNotificationLedger.recordForActive(context, id)
    }

    /**
     * The app's own locale, or the system one when no per-app language is set.
     *
     * `AppCompatDelegate` swaps resources per activity on API < 33, so a
     * receiver's `context.resources` can still be the system locale there; the
     * per-app choice lives in `AppCompatDelegate.getApplicationLocales()`, which
     * is what the language screen writes.
     */
    internal fun localizedContext(
        context: Context,
        locales: LocaleListCompat = AppCompatDelegate.getApplicationLocales(),
    ): Context {
        if (locales.isEmpty) return context
        val configuration = Configuration(context.resources.configuration)
        configuration.setLocales(android.os.LocaleList.forLanguageTags(locales.toLanguageTags()))
        return context.createConfigurationContext(configuration)
    }
}
