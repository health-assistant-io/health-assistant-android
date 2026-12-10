package io.healthassistant.shared.source

import io.healthassistant.shared.healthconnect.HcType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * W1.2 store migration: the pre-W1.2 `Map<HcType, Long>` timestamps become
 * "resume the walk from this time", and the encoded state round-trips. An
 * existing new-format state always wins over its legacy value.
 */
class HcCursorCodecTest {
    @Test
    fun `a window state round-trips`() {
        val state = HcCursorState.window(1_000L, untilMs = 9_000L)
        assertEquals(state, HcCursorCodec.decode(HcCursorCodec.encode(state)))
    }

    @Test
    fun `a caught-up window state round-trips with a null target`() {
        val state = HcCursorState.window(1_000L)
        val decoded = HcCursorCodec.decode(HcCursorCodec.encode(state))
        assertEquals(state, decoded)
        assertNull(decoded?.backfillUntilMs)
    }

    @Test
    fun `a change token round-trips even when it contains a colon`() {
        val state = HcCursorState.token("abc:def:ghi", confirmedMs = 42L)
        assertEquals(state, HcCursorCodec.decode(HcCursorCodec.encode(state)))
    }

    @Test
    fun `a walking token state preserves its backfill target and token`() {
        val state = HcCursorState(changesToken = "tok:en", windowMs = 1_000L, backfillUntilMs = 9_000L)
        assertEquals(state, HcCursorCodec.decode(HcCursorCodec.encode(state)))
    }

    @Test
    fun `a missing watermark stays null instead of decoding as zero`() {
        val state = HcCursorState(changesToken = "tok")
        val decoded = HcCursorCodec.decode(HcCursorCodec.encode(state))
        assertEquals(state, decoded)
        assertNull(decoded?.windowMs)
    }

    @Test
    fun `a legacy timestamp becomes a resume-from-this-time walk`() {
        val migrated =
            HcCursorCodec.migrateLegacy(
                legacy = mapOf(HcType.HEART_RATE to 5_000L, HcType.STEPS to 7_000L),
                current = emptyMap(),
            )

        assertEquals(HcCursorState.window(5_000L), migrated[HcType.HEART_RATE])
        assertEquals(HcCursorState.window(7_000L), migrated[HcType.STEPS])
        assertNull(migrated[HcType.HEART_RATE]?.changesToken)
    }

    @Test
    fun `a current state wins over a stale legacy value`() {
        val current = HcCursorState.token("t1", confirmedMs = 9_000L)
        val migrated =
            HcCursorCodec.migrateLegacy(
                legacy = mapOf(HcType.HEART_RATE to 5_000L),
                current = mapOf(HcType.HEART_RATE to current),
            )

        assertEquals(current, migrated[HcType.HEART_RATE])
    }

    @Test
    fun `a malformed or blank value decodes to null`() {
        assertNull(HcCursorCodec.decode(null))
        assertNull(HcCursorCodec.decode(""))
        assertNull(HcCursorCodec.decode("garbage"))
        assertNull(HcCursorCodec.decode("x:1:2"))
    }
}
