package io.healthassistant.shared.reminders

import kotlinx.datetime.TimeZone
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Instant

/**
 * W2.3.3 — the device quiet hours follow the server's rule: a wrapping window,
 * an inert malformed window, a per-kind allow list, and an unbreakable
 * security/system/clinical exemption.
 */
class QuietHoursTest {
    private val athens = TimeZone.of("Europe/Athens")

    private fun window(
        start: String = "22:00",
        end: String = "07:00",
        allow: Set<String> = emptySet(),
    ) = QuietHoursWindow.parse(start, end, athens.id, allow)!!

    private fun at(iso: String) = Instant.parse(iso)

    @Test
    fun `inside the wrapping window suppresses a medication reminder`() {
        // 23:00 Athens (EET, UTC+2 in December).
        val w = window()
        assertTrue(w.suppresses("medication", "scheduled", at("2026-12-11T21:00:00Z"), athens))
    }

    @Test
    fun `after the window ends nothing is suppressed`() {
        val w = window()
        // 07:00 Athens is the exclusive end, so a dose at 07:00 is delivered.
        assertFalse(w.suppresses("medication", "scheduled", at("2026-12-11T05:00:00Z"), athens))
    }

    @Test
    fun `a window that does not wrap only covers its own span`() {
        val w = window(start = "12:00", end = "13:00")
        assertTrue(w.suppresses("medication", "scheduled", at("2026-12-11T10:30:00Z"), athens))
        assertFalse(w.suppresses("medication", "scheduled", at("2026-12-11T11:30:00Z"), athens))
    }

    @Test
    fun `start equal to end is off, never an all day mute`() {
        assertNull(QuietHoursWindow.parse("08:00", "08:00", athens.id))
    }

    @Test
    fun `a malformed clock makes the window inert`() {
        assertNull(QuietHoursWindow.parse("25:99", "07:00", athens.id))
        assertNull(QuietHoursWindow.parse("not a time", "07:00", athens.id))
        assertNull(QuietHoursWindow.parse(null, "07:00", athens.id))
    }

    @Test
    fun `security system and clinical kinds are never suppressed`() {
        val w = window()
        listOf("security", "system", "clinical", "source:SYSTEM").forEach { kind ->
            assertFalse(
                "$kind must survive quiet hours",
                w.suppresses(kind, kind, at("2026-12-11T21:00:00Z"), athens),
            )
        }
    }

    @Test
    fun `the per-kind allow list exempts only the named kind`() {
        val w = window(allow = setOf("medication"))
        assertFalse(w.suppresses("medication", "scheduled", at("2026-12-11T21:00:00Z"), athens))
        assertTrue(w.suppresses("alert", "rule", at("2026-12-11T21:00:00Z"), athens))
    }

    @Test
    fun `a bad zone id falls back to the caller zone instead of muting`() {
        val w = QuietHoursWindow.parse("22:00", "07:00", "Not/AZone")!!
        assertTrue(w.suppresses("medication", "scheduled", at("2026-12-11T21:00:00Z"), athens))
    }
}
