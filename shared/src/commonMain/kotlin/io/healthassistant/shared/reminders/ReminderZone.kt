package io.healthassistant.shared.reminders

import kotlinx.datetime.TimeZone

/**
 * Resolve the one IANA zone the reminder schedule is evaluated in, in precedence
 * order: the signed-in **user's** zone, then the **tenant's**, then the
 * **device's**. A missing or unparseable id falls through to the next candidate,
 * so a bad server value can never leave the reminder without a zone.
 *
 * The bridge does not serve a user/tenant zone today (`PATCH /me/timezone`
 * exists only on the web API), so the app passes `null` for both and the device
 * zone wins; the precedence is fixed here so it is a one-line change once the
 * wire carries them.
 */
fun resolveReminderZone(
    userZoneId: String?,
    tenantZoneId: String?,
    deviceZoneId: String?,
): TimeZone =
    parseZone(userZoneId)
        ?: parseZone(tenantZoneId)
        ?: parseZone(deviceZoneId)
        ?: TimeZone.currentSystemDefault()

private fun parseZone(zoneId: String?): TimeZone? =
    zoneId?.trim()?.takeIf { it.isNotEmpty() }?.let { id ->
        runCatching { TimeZone.of(id) }.getOrNull()
    }
