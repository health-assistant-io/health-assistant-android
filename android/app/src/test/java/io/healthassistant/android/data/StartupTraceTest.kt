package io.healthassistant.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupTraceTest {
    private class FakeClock(
        vararg steps: Long,
    ) {
        private val values = steps
        private var index = 0

        fun next(): Long = values[index.coerceAtMost(values.lastIndex)].also { index++ }
    }

    private fun traceOf(
        origin: Long,
        vararg steps: Long,
    ) = StartupTrace(FakeClock(*steps)::next, origin)

    @Test
    fun `phases report completion offsets from process start`() {
        val trace = traceOf(1_000, 1_050, 1_400)

        trace.mark("migrate")
        trace.mark("db-open")

        assertEquals(listOf("migrate" to 50L, "db-open" to 400L), trace.phases())
        assertEquals(400L, trace.totalMs())
    }

    @Test
    fun `breakdown reports consecutive phase durations from process start`() {
        val trace = traceOf(0, 20, 120, 950)

        trace.mark("onCreate")
        trace.mark("db-key")
        trace.mark("db-open")

        assertEquals(
            listOf("onCreate" to 20L, "db-key" to 100L, "db-open" to 830L),
            trace.breakdown(),
        )
    }

    @Test
    fun `breakdown reports a zero duration for two marks at the same instant`() {
        val trace = traceOf(0, 50, 50)

        trace.mark("a")
        trace.mark("b")

        assertEquals(listOf("a" to 50L, "b" to 0L), trace.breakdown())
    }

    @Test
    fun `total is first-content and a later sync cannot fake an overrun`() {
        val trace = traceOf(0, 100, STARTUP_BUDGET_MS, STARTUP_BUDGET_MS + 2_000)

        trace.mark("db-open")
        trace.mark("first-content")
        trace.mark("sync-done")

        assertEquals(STARTUP_BUDGET_MS, trace.totalMs())
        assertFalse(trace.overBudget())
    }

    @Test
    fun `a milestone flushes the breakdown exactly once`() {
        val gate = FlushOnce()

        assertTrue(gate.register("first-content"))
        assertFalse("a second first-content must not flush again", gate.register("first-content"))
        assertTrue(gate.register("sync-start"))
        assertFalse(gate.register("sync-start"))
    }

    @Test
    fun `the watchdog is suppressed once first content flushed`() {
        val gate = FlushOnce()

        assertTrue(gate.register("first-content"))
        assertFalse("a hang after content must not emit a second breakdown", gate.register("watchdog"))
    }

    @Test
    fun `a non-milestone label never flushes`() {
        val gate = FlushOnce()

        assertFalse(gate.register("cache-observations"))
        assertTrue(gate.register("sync-done"))
    }

    @Test
    fun `the budget is inclusive at the configured boundary`() {
        val atBudget = traceOf(0, STARTUP_BUDGET_MS)
        atBudget.mark("db-open")
        assertFalse(atBudget.overBudget())

        val justOver = traceOf(0, STARTUP_BUDGET_MS + 1)
        justOver.mark("db-open")
        assertTrue(justOver.overBudget())
    }

    @Test
    fun `an empty trace is within budget`() {
        assertFalse(traceOf(0, 0).overBudget())
    }

    @Test
    fun `a warm open marks the open and reports success`() {
        val trace = traceOf(0, 42)
        var opened = false

        val ready = warmCache({ opened = true }, trace)

        assertTrue(opened)
        assertTrue(ready)
        assertEquals(listOf("db-open" to 42L), trace.phases())
    }

    @Test
    fun `a failed warm open is recorded and never thrown`() {
        val trace = traceOf(0, 42)

        val ready = warmCache({ throw SecureStorageUnavailableException() }, trace)

        assertFalse(ready)
        assertEquals(
            listOf("db-open-failed:SecureStorageUnavailableException" to 42L),
            trace.phases(),
        )
    }
}
