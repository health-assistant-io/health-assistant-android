package io.healthassistant.android.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The push copy map must cover every kind the server can push, or that kind
 * silently falls back to the server's English template.
 *
 * The list mirrors `core/backend/app/models/enums.py::NotificationType` and
 * `services/notifications/push_payload.py::PUSH_COPY`. A kind added there
 * reaches this app as a fallback (English) until it is added here — that is the
 * intended forward-compatibility behaviour, not a bug, but this test is where
 * the app-side gap becomes visible.
 */
class PushCopiesTest {
    private val serverTypes =
        listOf(
            "MEDICATION_REMINDER",
            "EXAMINATION_REMINDER",
            "BIOMARKER_ALERT",
            "BIOMARKER_THRESHOLD",
            "OUT_OF_RANGE",
            "CALENDAR_EVENT",
            "AI_SUGGESTION",
            "HITL_TASK",
            "AGENT_RESULT",
            "INTEGRATION_EVENT",
            "SYNC_FAILURE",
            "SYSTEM_UPDATE",
            "SYSTEM_BROADCAST",
            "SYSTEM_ERROR",
            "CLINICAL_EVENT",
            "SECURITY_EVENT",
            "DIGEST",
            "CUSTOM",
        )

    @Test
    fun every_server_kind_has_app_copy() {
        val missing = serverTypes.filter { PushCopies.forType(it) == null }
        assertEquals("push kinds with no app copy (they would show English): $missing", emptyList<String>(), missing)
    }

    @Test
    fun type_matching_is_case_and_whitespace_insensitive() {
        assertNotNull(PushCopies.forType("medication_reminder"))
        assertNotNull(PushCopies.forType(" MEDICATION_REMINDER "))
    }

    @Test
    fun an_unknown_kind_returns_null_so_the_receiver_can_fall_back() {
        assertNull(PushCopies.forType("SOME_FUTURE_KIND"))
        assertNull(PushCopies.forType(""))
    }
}
