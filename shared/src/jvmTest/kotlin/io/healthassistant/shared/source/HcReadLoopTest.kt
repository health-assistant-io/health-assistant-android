package io.healthassistant.shared.source

import io.healthassistant.shared.healthconnect.HcType
import io.healthassistant.shared.healthconnect.RawSample
import io.healthassistant.shared.time.Clock
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * BUG-001 regression: a failing per-type read must leave that type's cursor
 * unchanged so the window is retried, while the other types still advance.
 */
class HcReadLoopTest {
    private val nowMs = 10_000_000L
    private val clock = Clock { nowMs }
    private val stepMs = 1_000L

    private fun sample(type: HcType) =
        RawSample(hcType = type, value = 1.0, unit = type.defaultUnit, timestamp = "2026-12-09T10:00:00Z")

    private class FakeReader(
        private val samples: Map<HcType, List<RawSample>>,
        private val failing: Set<HcType>,
    ) : HcReader {
        val calls = mutableListOf<Triple<HcType, Long, Long>>()

        override suspend fun read(
            type: HcType,
            sinceMs: Long,
            untilMs: Long,
        ): List<RawSample> {
            calls += Triple(type, sinceMs, untilMs)
            if (type in failing) throw HcPermissionException("permission revoked")
            return samples[type].orEmpty()
        }
    }

    @Test
    fun `failing type keeps its cursor and retries the same window`() = runBlocking {
        val reader =
            FakeReader(
                samples = mapOf(HcType.HEART_RATE to listOf(sample(HcType.HEART_RATE))),
                failing = setOf(HcType.STEPS),
            )
        val loop = HcReadLoop(reader, clock, stepMs)

        val since = mapOf(HcType.HEART_RATE to 1_000L, HcType.STEPS to 2_000L)
        val first = loop.read(setOf(HcType.HEART_RATE, HcType.STEPS), since)

        assertEquals(2_000L, first.newCursors[HcType.HEART_RATE])
        assertNull(first.newCursors[HcType.STEPS])
        assertEquals(HcErrorClass.PERMISSION, first.health[HcType.STEPS]?.lastErrorClass)
        assertNull(first.health[HcType.HEART_RATE]?.lastErrorClass)

        val second = loop.read(setOf(HcType.HEART_RATE, HcType.STEPS), since + first.newCursors)

        val lastSteps = reader.calls.last { it.first == HcType.STEPS }
        assertEquals(2_000L, lastSteps.second)
        assertEquals(3_000L, lastSteps.third)
        assertEquals(3_000L, second.newCursors[HcType.HEART_RATE])
        assertNull(second.newCursors[HcType.STEPS])
    }

    @Test
    fun `a successful empty read still advances the cursor`() = runBlocking {
        val reader = FakeReader(emptyMap(), emptySet())
        val loop = HcReadLoop(reader, clock, stepMs)

        val result = loop.read(setOf(HcType.WEIGHT), mapOf(HcType.WEIGHT to 5_000L))

        assertEquals(6_000L, result.newCursors[HcType.WEIGHT])
        assertNull(result.health[HcType.WEIGHT]?.lastErrorClass)
        assertEquals(6_000L, result.health[HcType.WEIGHT]?.lastSuccessCursorMs)
    }

    @Test
    fun `classifies the shared error types without exposing health values`() {
        assertEquals(HcErrorClass.PERMISSION, HcReadLoop.classify(HcPermissionException()))
        assertEquals(HcErrorClass.AUTH, HcReadLoop.classify(HcAuthException()))
        assertEquals(HcErrorClass.TRANSIENT, HcReadLoop.classify(HcTransientException()))
        assertEquals(HcErrorClass.PROTOCOL, HcReadLoop.classify(IllegalStateException()))
    }

    @Test
    fun `a success after a failure clears the stored error`() {
        val failed =
            HcTypeHealth()
                .afterRead(HcTypeHealth(lastErrorClass = HcErrorClass.PERMISSION, lastErrorAtMs = 1_000L))
        assertEquals(HcErrorClass.PERMISSION, failed.lastErrorClass)

        val recovered =
            failed.afterRead(HcTypeHealth(lastSuccessAtMs = 2_000L, lastSuccessCursorMs = 2_000L))

        assertNull(recovered.lastErrorClass)
        assertNull(recovered.lastErrorAtMs)
        assertEquals(2_000L, recovered.lastSuccessAtMs)
        assertEquals(2_000L, recovered.lastSuccessCursorMs)
    }
}
