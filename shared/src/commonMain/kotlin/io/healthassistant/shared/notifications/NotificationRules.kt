package io.healthassistant.shared.notifications

import io.healthassistant.bridge.NotificationKind

/** Where a notification rule is enforced: the server or this device only. */
enum class RuleSource { SERVER, DEVICE }

/** One row of the unified notification settings list. */
data class UnifiedNotificationRule(
    val id: String,
    val label: String,
    val group: String?,
    val source: RuleSource,
    val enabled: Boolean,
    val mutable: Boolean,
    val pending: Boolean = false,
)

/** A device-only rule presented beside the server kinds. */
data class DeviceNotificationRule(
    val id: String,
    val label: String,
    val enabled: Boolean,
    val group: String? = null,
)

/**
 * Pure merge of the server's `GET /notifications/preferences` kinds and the
 * rules that live only on this device (local alert rules, the medication
 * reminder master). Keeping this in the shared core makes the source labels and
 * the mute isolation JVM-testable without Android.
 *
 * **Conflict rule.** A server rule and a device rule can cover the same topic
 * (e.g. a server `source:SCHEDULED` kind and the local medication reminder).
 * They are never collapsed or silently overridden: both rows stay visible,
 * labelled by source. Device delivery of that topic requires **both** to be
 * enabled ([effectiveDeviceDelivery]), so a server mute silences its own sends
 * and a device mute silences the local notification; neither disables the other
 * row. Re-enabling the other source can never bypass the muted one.
 *
 * **Immutable rules.** Safety-critical kinds (`source:SYSTEM`, any security
 * kind) are never mutable on the client even if the server advertises them as
 * mutable. Muting medication therefore cannot suppress security or system
 * delivery.
 */
object NotificationRuleMerge {
    private val IMMUTABLE_KINDS = setOf("source:SYSTEM")

    fun merge(
        server: List<NotificationKind>,
        device: List<DeviceNotificationRule>,
    ): List<UnifiedNotificationRule> =
        server.map { kind ->
            UnifiedNotificationRule(
                id = kind.kindId,
                label = kind.label ?: kind.kindId,
                group = kind.group,
                source = RuleSource.SERVER,
                enabled = kind.enabled ?: kind.defaultEnabled,
                mutable = kind.mutable && !isImmutableKind(kind.kindId),
            )
        } + device.map { rule ->
            UnifiedNotificationRule(
                id = rule.id,
                label = rule.label,
                group = rule.group,
                source = RuleSource.DEVICE,
                enabled = rule.enabled,
                mutable = true,
            )
        }

    /** Safety-critical kinds are never mutable on the device. */
    fun isImmutableKind(kindId: String): Boolean =
        kindId in IMMUTABLE_KINDS || kindId.uppercase().contains("SECURITY")

    /**
     * Return [rows] with only [id] changed. An immutable row and every other
     * row are left untouched, so muting one kind cannot mute another.
     */
    fun toggle(
        rows: List<UnifiedNotificationRule>,
        id: String,
        enabled: Boolean,
    ): List<UnifiedNotificationRule> =
        rows.map { row ->
            when {
                row.id != id -> row
                !row.mutable -> row
                else -> row.copy(enabled = enabled)
            }
        }

    /** Both sources must allow the topic before this device posts it. */
    fun effectiveDeviceDelivery(
        serverEnabled: Boolean,
        deviceEnabled: Boolean,
    ): Boolean = serverEnabled && deviceEnabled
}
