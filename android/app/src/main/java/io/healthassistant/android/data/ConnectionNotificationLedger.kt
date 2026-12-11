package io.healthassistant.android.data

import android.content.Context

/**
 * Which posted notification ids belong to which connection, so a purge can
 * cancel only that connection's notifications instead of every app notification.
 * Stores ids only — never notification text or PHI.
 */
object ConnectionNotificationLedger {
    private const val PREFS = "ha_notification_ledger"
    private const val IDS_PREFIX = "ids:"

    fun record(
        context: Context,
        connectionId: String,
        notificationId: Int,
    ) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val key = IDS_PREFIX + connectionId
        val ids = prefs.getStringSet(key, emptySet()).orEmpty().toMutableSet()
        if (ids.add(notificationId.toString())) {
            prefs.edit().putStringSet(key, ids).apply()
        }
    }

    fun recordForActive(
        context: Context,
        notificationId: Int,
    ) {
        val connectionId = CredentialStore(context).load()?.integrationId ?: return
        record(context, connectionId, notificationId)
    }

    fun ids(
        context: Context,
        connectionId: String,
    ): Set<Int> =
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(IDS_PREFIX + connectionId, emptySet())
            .orEmpty()
            .mapNotNull(String::toIntOrNull)
            .toSet()

    fun clear(
        context: Context,
        connectionId: String,
    ) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(IDS_PREFIX + connectionId)
            .apply()
    }
}
