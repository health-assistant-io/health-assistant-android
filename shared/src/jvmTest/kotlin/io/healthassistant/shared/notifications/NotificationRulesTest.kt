package io.healthassistant.shared.notifications

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** W2.4 — the unified notification list keeps server and device rules in one
 *  list, labels the source, and never lets one kind's mute leak into another. */
class NotificationRulesTest {
    @Test
    fun `merge keeps server and device rules together with source labels`() {
        val rows =
            NotificationRuleMerge.merge(
                server =
                    listOf(
                        kind("source:SCHEDULED", label = "Reminders", enabled = true),
                        kind("source:SYSTEM", label = "System", enabled = true),
                    ),
                device =
                    listOf(
                        DeviceNotificationRule("device:medication_reminders", "Medication reminders", enabled = true),
                        DeviceNotificationRule("device:alert:1", "Heart rate alert", enabled = false),
                    ),
            )

        assertEquals(4, rows.size)
        assertEquals(listOf(RuleSource.SERVER, RuleSource.SERVER, RuleSource.DEVICE, RuleSource.DEVICE), rows.map { it.source })
        assertEquals("Reminders", rows[0].label)
        assertEquals("Medication reminders", rows[2].label)
        assertTrue(rows[2].mutable)
    }

    @Test
    fun `server enabled falls back to default when null`() {
        val rows =
            NotificationRuleMerge.merge(
                listOf(kind("channel:EMAIL", enabled = null, defaultEnabled = false)),
                emptyList(),
            )
        assertFalse(rows.single().enabled)

        val enabledByDefault =
            NotificationRuleMerge.merge(
                listOf(kind("channel:PUSH", enabled = null, defaultEnabled = true)),
                emptyList(),
            )
        assertTrue(enabledByDefault.single().enabled)
    }

    @Test
    fun `security and system kinds are never mutable`() {
        val rows =
            NotificationRuleMerge.merge(
                server =
                    listOf(
                        kind("source:SYSTEM", mutable = true),
                        kind("source:CLINICAL", mutable = true),
                        kind("source:SCHEDULED", mutable = true),
                    ),
                device = emptyList(),
            )

        assertFalse(rows.first { it.id == "source:SYSTEM" }.mutable)
        assertTrue(rows.first { it.id == "source:SCHEDULED" }.mutable)
        assertTrue(NotificationRuleMerge.isImmutableKind("integration:abc:security_event"))
        assertTrue(NotificationRuleMerge.isImmutableKind("source:SYSTEM"))
    }

    @Test
    fun `muting medication leaves security and system enabled`() {
        val rows = safetyRows()
        val muted = NotificationRuleMerge.toggle(rows, "source:SCHEDULED", enabled = false)

        assertFalse(row(muted, "source:SCHEDULED").enabled)
        assertTrue(row(muted, "source:SYSTEM").enabled)
        assertTrue(row(muted, "source:CLINICAL").enabled)
        assertTrue(row(muted, "device:alert:1").enabled)
    }

    @Test
    fun `muting security cannot mute medication or system`() {
        val rows = safetyRows()

        val attempted = NotificationRuleMerge.toggle(rows, "source:SYSTEM", enabled = false)

        assertTrue(row(attempted, "source:SYSTEM").enabled)
        assertTrue(row(attempted, "source:SCHEDULED").enabled)
        assertTrue(row(attempted, "source:CLINICAL").enabled)
    }

    private fun safetyRows(): List<UnifiedNotificationRule> =
        NotificationRuleMerge.merge(
            server =
                listOf(
                    kind("source:SCHEDULED", enabled = true),
                    kind("source:SYSTEM", enabled = true),
                    kind("source:CLINICAL", enabled = true),
                ),
            device = listOf(DeviceNotificationRule("device:alert:1", "Heart rate alert", enabled = true)),
        )

    private fun row(
        rows: List<UnifiedNotificationRule>,
        id: String,
    ): UnifiedNotificationRule = rows.first { it.id == id }

    @Test
    fun `the preference wire keys are pinned to the server contract`() {
        val dto = kind("source:RULE", label = "Rules", enabled = false, defaultEnabled = true)
        val encoded =
            Json { encodeDefaults = true }
                .encodeToJsonElement(ServerNotificationPreference.serializer(), dto)
                .jsonObject

        assertEquals(
            setOf("kind_id", "label", "group", "manage_url", "mutable", "default_enabled", "enabled"),
            encoded.keys,
        )

        val decoded =
            Json { ignoreUnknownKeys = true }
                .decodeFromString(
                    ServerNotificationPreference.serializer(),
                    """
                    {"kind_id":"source:RULE","label":"Rules","group":"source",
                     "manage_url":"/notifications/settings","mutable":true,
                     "default_enabled":true,"enabled":false,"unknown":"ignored"}
                    """.trimIndent(),
                )
        assertEquals(dto, decoded)
    }

    private fun kind(
        id: String,
        label: String? = id,
        enabled: Boolean? = true,
        mutable: Boolean = true,
        defaultEnabled: Boolean = false,
    ): ServerNotificationPreference =
        ServerNotificationPreference(
            kindId = id,
            label = label,
            group = "source",
            manageUrl = "/notifications/settings",
            mutable = mutable,
            defaultEnabled = defaultEnabled,
            enabled = enabled,
        )
}
