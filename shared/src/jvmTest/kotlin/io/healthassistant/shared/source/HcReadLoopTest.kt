package io.healthassistant.shared.source

import io.healthassistant.shared.healthconnect.HcType
import io.healthassistant.shared.healthconnect.RawSample
import io.healthassistant.shared.time.Clock
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * W1.2: record reads advance an opaque `getChanges` token; aggregate types keep
 * a bounded window walk. An invalid token resumes from the last confirmed
 * watermark (never "now"), and a killed backfill resumes from its checkpoint.
 */
class HcReadLoopTest {
    private val nowMs = 1_000_000_000L
    private val clock = Clock { nowMs }
    private val day = HcReadConfig.DAY_MS

    private fun sample(
        type: HcType,
        timeMs: Long = nowMs,
    ) = RawSample(
        hcType = type,
        value = 1.0,
        unit = type.defaultUnit,
        timestamp = kotlin.time.Instant.fromEpochMilliseconds(timeMs).toString(),
    )

    private class FakeReader(
        private val windowSamples: (HcType, Long, Long) -> List<RawSample> = { _, _, _ -> emptyList() },
        private val changesPage: ((HcType, String) -> HcChangesPage)? = null,
        private val invalidTokens: Set<String> = emptySet(),
    ) : HcReader {
        val windowCalls = mutableListOf<Triple<HcType, Long, Long>>()
        val changesCalls = mutableListOf<Pair<HcType, String>>()
        var initialTokenCalls = 0
        private var tokenCounter = 0

        override suspend fun readWindow(
            type: HcType,
            sinceMs: Long,
            untilMs: Long,
        ): List<RawSample> {
            windowCalls += Triple(type, sinceMs, untilMs)
            return windowSamples(type, sinceMs, untilMs)
        }

        override suspend fun readChanges(
            type: HcType,
            token: String,
        ): HcChangesPage {
            changesCalls += type to token
            if (token in invalidTokens) throw HcInvalidTokenException()
            return changesPage?.invoke(type, token) ?: HcChangesPage(emptyList(), "next-$token")
        }

        override suspend fun initialToken(type: HcType): String {
            initialTokenCalls++
            return "init-${type.name}-${tokenCounter++}"
        }
    }

    @Test
    fun `a change token advances and a late-arriving sample is not skipped`() = runBlocking {
        val late = sample(HcType.HEART_RATE, timeMs = 1L) // old timestamp, new upsert
        val reader =
            FakeReader(
                changesPage = { _, _ -> HcChangesPage(listOf(late), nextToken = "t2", hasMore = false) },
            )
        val loop = HcReadLoop(reader, clock)

        val result =
            loop.read(
                setOf(HcType.HEART_RATE),
                mapOf(HcType.HEART_RATE to HcCursorState.token("t1", confirmedMs = nowMs - 60_000L)),
            )

        assertEquals(listOf(late), result.samples)
        assertEquals("t2", result.newCursors[HcType.HEART_RATE]?.changesToken)
        assertEquals(nowMs, result.newCursors[HcType.HEART_RATE]?.windowMs)
        assertTrue(result.caughtUp[HcType.HEART_RATE] == true)
        assertEquals(listOf(HcType.HEART_RATE to "t1"), reader.changesCalls)
    }

    @Test
    fun `an invalid token resumes from the last confirmed cursor never now`() = runBlocking {
        val confirmedMs = nowMs - 60_000L
        val reader =
            FakeReader(
                windowSamples = { type, _, _ -> listOf(sample(type, timeMs = confirmedMs)) },
                invalidTokens = setOf("stale"),
            )
        val loop = HcReadLoop(reader, clock)

        val result =
            loop.read(
                setOf(HcType.WEIGHT),
                mapOf(HcType.WEIGHT to HcCursorState.token("stale", confirmedMs = confirmedMs)),
            )

        assertEquals(1, reader.windowCalls.size)
        val (type, since, until) = reader.windowCalls.single()
        assertEquals(HcType.WEIGHT, type)
        assertEquals("must resume from the confirmed watermark", confirmedMs, since)
        assertEquals(nowMs, until)
        assertEquals(1, result.samples.size)
        assertEquals(nowMs, result.newCursors[HcType.WEIGHT]?.windowMs)
        assertTrue(result.newCursors[HcType.WEIGHT]?.changesToken?.startsWith("init-WEIGHT") == true)
        assertTrue(result.caughtUp[HcType.WEIGHT] == true)
    }

    @Test
    fun `a killed backfill resumes from its per-type checkpoint`() = runBlocking {
        val floor = nowMs - 90 * day
        val initial = HcCursorState.window(floor, untilMs = nowMs)
        val config = HcReadConfig(windowStepMs = 30 * day, maxWindowPasses = 1)

        val firstReader = FakeReader()
        val first = HcReadLoop(firstReader, clock, config).read(setOf(HcType.HEART_RATE), mapOf(HcType.HEART_RATE to initial))
        val checkpoint = first.newCursors.getValue(HcType.HEART_RATE)
        assertEquals(floor + 30 * day, checkpoint.windowMs)
        assertEquals(nowMs, checkpoint.backfillUntilMs)
        assertFalse(first.caughtUp.getValue(HcType.HEART_RATE))

        // "Kill": discard samples; resume only from the persisted checkpoint.
        val resumeReader = FakeReader()
        HcReadLoop(resumeReader, clock, config).read(setOf(HcType.HEART_RATE), mapOf(HcType.HEART_RATE to checkpoint))
        assertEquals("resume at the checkpoint, not the floor", floor + 30 * day, resumeReader.windowCalls.first().second)
    }

    @Test
    fun `the token is fetched once and not re-taken on the next backfill pass`() = runBlocking {
        val reader = FakeReader()
        val loop = HcReadLoop(reader, clock, HcReadConfig(windowStepMs = day, maxWindowPasses = 1))
        val initial = HcCursorState.window(0L, untilMs = 2 * day)

        val first = loop.read(setOf(HcType.HEART_RATE), mapOf(HcType.HEART_RATE to initial))
        val checkpoint = first.newCursors.getValue(HcType.HEART_RATE)
        assertEquals(1, reader.initialTokenCalls)
        assertTrue("the walk token is persisted", checkpoint.changesToken != null)

        loop.read(setOf(HcType.HEART_RATE), mapOf(HcType.HEART_RATE to checkpoint))
        assertEquals("the persisted token is reused", 1, reader.initialTokenCalls)
    }

    @Test
    fun `a page cap failure is reported and keeps the cursor`() = runBlocking {
        val reader =
            object : HcReader {
                override suspend fun readWindow(
                    type: HcType,
                    sinceMs: Long,
                    untilMs: Long,
                ): List<RawSample> = readAllPages(10) { page -> HcPage(listOf(sample(type)), "page-$page") }

                override suspend fun readChanges(
                    type: HcType,
                    token: String,
                ): HcChangesPage = HcChangesPage(emptyList(), token)

                override suspend fun initialToken(type: HcType): String = "init"
            }
        val result =
            HcReadLoop(reader, clock, HcReadConfig(windowStepMs = day, maxWindowPasses = 1))
                .read(setOf(HcType.HEART_RATE), mapOf(HcType.HEART_RATE to HcCursorState.window(1_000L)))

        assertNull("unread pages must not advance the cursor", result.newCursors[HcType.HEART_RATE])
        assertEquals(HcErrorClass.PAGE_LIMIT, result.health[HcType.HEART_RATE]?.lastErrorClass)
    }

    @Test
    fun `reading more than ten pages throws instead of returning a partial set`() = runBlocking {
        var pages = 0
        val failure =
            runCatching {
                readAllPages(10) { pageToken ->
                    pages++
                    HcPage(listOf(pageToken ?: "start"), "next-$pages")
                }
            }.exceptionOrNull()

        assertEquals(10, pages)
        assertTrue(failure is HcPageLimitException)
    }

    @Test
    fun `aggregate types keep a bounded daily walk and never ask for a change token`() = runBlocking {
        val floor = nowMs - 90 * day
        val aggregates = setOf(HcType.STEPS, HcType.DISTANCE, HcType.CALORIES)
        val reader = FakeReader()
        val loop = HcReadLoop(reader, clock)

        val result =
            loop.read(
                aggregates,
                aggregates.associateWith { HcCursorState.window(floor, untilMs = nowMs) },
            )

        assertTrue(reader.changesCalls.isEmpty())
        aggregates.forEach { type ->
            val calls = reader.windowCalls.filter { it.first == type }
            assertEquals("one walk window per day", 90, calls.size)
            assertTrue(calls.all { it.third - it.second <= day })
            assertEquals(nowMs, result.newCursors[type]?.windowMs)
            assertTrue(result.caughtUp.getValue(type))
        }
    }

    @Test
    fun `an aggregate walk yields one sample per local day across a multi-day range`() = runBlocking {
        val days = 5
        val floor = nowMs - days * day
        val reader =
            FakeReader(
                windowSamples = { type, _, untilMs -> listOf(sample(type, timeMs = untilMs)) },
            )
        val loop = HcReadLoop(reader, clock)

        val result =
            loop.read(
                setOf(HcType.STEPS),
                mapOf(HcType.STEPS to HcCursorState.window(floor, untilMs = nowMs)),
            )

        val calls = reader.windowCalls.filter { it.first == HcType.STEPS }
        assertEquals(days, calls.size)
        assertTrue("every window is at most one day", calls.all { it.third - it.second <= day })
        assertEquals("one sample per day", days, result.samples.size)
        assertEquals("one distinct day per sample", days, result.samples.mapNotNull { it.timestamp }.distinct().size)
        assertTrue(result.caughtUp.getValue(HcType.STEPS))
    }

    @Test
    fun `a pass budget bounds the walk by wall-clock minutes`() = runBlocking {
        var now = 0L
        val advancingClock = Clock { now }
        val target = 10 * day
        val reader =
            FakeReader(
                windowSamples = { type, _, untilMs ->
                    now = untilMs
                    listOf(sample(type, timeMs = untilMs))
                },
            )
        val config = HcReadConfig(windowStepMs = day, maxWindowPasses = 10, passBudgetMs = 2 * day)
        val loop = HcReadLoop(reader, advancingClock, config)

        val result =
            loop.read(
                setOf(HcType.HEART_RATE),
                mapOf(HcType.HEART_RATE to HcCursorState.window(0L, untilMs = target)),
            )

        assertEquals("two day-windows fit in a two-day budget", 2, result.samples.size)
        assertEquals(2 * day, result.newCursors[HcType.HEART_RATE]?.windowMs)
        assertFalse(result.caughtUp.getValue(HcType.HEART_RATE))
    }

    @Test
    fun `a deletion-only changes page advances the token without a sample`() = runBlocking {
        val reader =
            FakeReader(
                changesPage = { _, _ -> HcChangesPage(emptyList(), nextToken = "after-deletion", hasMore = false) },
            )
        val loop = HcReadLoop(reader, clock)

        val result =
            loop.read(
                setOf(HcType.WEIGHT),
                mapOf(HcType.WEIGHT to HcCursorState.token("t1", confirmedMs = 1L)),
            )

        assertTrue(result.samples.isEmpty())
        assertEquals("after-deletion", result.newCursors[HcType.WEIGHT]?.changesToken)
        assertTrue(result.caughtUp.getValue(HcType.WEIGHT))
    }

    @Test
    fun `a failing type keeps its cursor and retries the same window`() = runBlocking {
        val reader =
            object : HcReader {
                val calls = mutableListOf<Triple<HcType, Long, Long>>()

                override suspend fun readWindow(
                    type: HcType,
                    sinceMs: Long,
                    untilMs: Long,
                ): List<RawSample> {
                    calls += Triple(type, sinceMs, untilMs)
                    if (type == HcType.STEPS) throw HcPermissionException("permission revoked")
                    return emptyList()
                }

                override suspend fun readChanges(
                    type: HcType,
                    token: String,
                ): HcChangesPage = HcChangesPage(emptyList(), token)

                override suspend fun initialToken(type: HcType): String = "init"
            }
        val loop = HcReadLoop(reader, clock, HcReadConfig(windowStepMs = day, maxWindowPasses = 1))
        val since =
            mapOf(
                HcType.HEART_RATE to HcCursorState.window(1_000L, untilMs = nowMs),
                HcType.STEPS to HcCursorState.window(2_000L, untilMs = nowMs),
            )

        val first = loop.read(setOf(HcType.HEART_RATE, HcType.STEPS), since)

        assertNull(first.newCursors[HcType.STEPS])
        assertEquals(HcErrorClass.PERMISSION, first.health[HcType.STEPS]?.lastErrorClass)
        assertEquals(1_000L + day, first.newCursors[HcType.HEART_RATE]?.windowMs)
        assertNull(first.health[HcType.HEART_RATE]?.lastErrorClass)

        val second = loop.read(setOf(HcType.HEART_RATE, HcType.STEPS), since + first.newCursors)
        val lastSteps = reader.calls.last { it.first == HcType.STEPS }
        assertEquals(2_000L, lastSteps.second)
        assertNull(second.newCursors[HcType.STEPS])
    }

    @Test
    fun `an invalid token wrapped in another exception is still recognised`() {
        val wrapped = RuntimeException("wrapped", InvalidChangesTokenException())

        assertTrue(wrapped.isInvalidChangesToken())
        assertTrue(RuntimeException("deep", IllegalStateException(wrapped)).isInvalidChangesToken())
        assertFalse(RuntimeException("unrelated").isInvalidChangesToken())
    }

    @Test
    fun `a forward clock jump is clamped to the last confirmed plus tolerance`() {
        val confirmed = 1_000_000L

        assertEquals(
            confirmed + HcClockSkew.FORWARD_TOLERANCE_MS,
            HcClockSkew.clampForwardJump(confirmed + 3 * day, confirmed),
        )
        assertEquals(
            "a normal elapsed window is not clamped",
            confirmed + day / 2,
            HcClockSkew.clampForwardJump(confirmed + day / 2, confirmed),
        )
        assertEquals(
            "no confirmed cursor means no clamp",
            confirmed + 3 * day,
            HcClockSkew.clampForwardJump(confirmed + 3 * day, null),
        )
    }

    @Test
    fun `a multi-day clock jump reads the clamped window not the jumped one`() = runBlocking {
        val confirmed = 1_000_000L
        val jumpedClock = Clock { confirmed + 3 * day }
        val reader = FakeReader(invalidTokens = setOf("stale"))

        val result =
            HcReadLoop(reader, jumpedClock)
                .read(
                    setOf(HcType.WEIGHT),
                    mapOf(HcType.WEIGHT to HcCursorState.token("stale", confirmedMs = confirmed)),
                )

        val (_, since, until) = reader.windowCalls.single()
        assertEquals("resume from the confirmed watermark", confirmed, since)
        assertEquals(
            "never read to the jumped wall clock",
            confirmed + HcClockSkew.FORWARD_TOLERANCE_MS,
            until,
        )
        assertEquals(
            "the fallback watermark stays clamped",
            confirmed + HcClockSkew.FORWARD_TOLERANCE_MS,
            result.newCursors[HcType.WEIGHT]?.windowMs,
        )
    }

    @Test
    fun `a token success does not advance its watermark past a forward jump`() = runBlocking {
        val confirmed = 1_000_000L
        val jumpedClock = Clock { confirmed + 3 * day }
        val reader =
            FakeReader(
                changesPage = { _, _ -> HcChangesPage(emptyList(), nextToken = "next", hasMore = false) },
            )

        val result =
            HcReadLoop(reader, jumpedClock)
                .read(
                    setOf(HcType.WEIGHT),
                    mapOf(HcType.WEIGHT to HcCursorState.token("t1", confirmedMs = confirmed)),
                )

        assertEquals(confirmed + HcClockSkew.FORWARD_TOLERANCE_MS, result.newCursors[HcType.WEIGHT]?.windowMs)
    }

    @Test
    fun `an exhausted changes page without a next token resumes the walk`() = runBlocking {
        val reader =
            FakeReader(
                changesPage = {
                    _, _ ->
                    HcChangesPage(listOf(sample(HcType.WEIGHT)), nextToken = null, hasMore = true)
                },
            )
        val loop = HcReadLoop(reader, clock)

        val result =
            loop.read(
                setOf(HcType.WEIGHT),
                mapOf(HcType.WEIGHT to HcCursorState.token("dead", confirmedMs = nowMs - 60_000L)),
            )

        assertEquals(1, result.samples.size)
        assertNull(result.newCursors[HcType.WEIGHT]?.changesToken)
        assertEquals(nowMs, result.newCursors[HcType.WEIGHT]?.windowMs)
        assertTrue(result.caughtUp.getValue(HcType.WEIGHT))
    }

    @Test
    fun `a denied type does not stop the granted types and is reported per type`() = runBlocking {
        val steps = sample(HcType.STEPS)
        val reader =
            object : HcReader {
                override suspend fun readWindow(
                    type: HcType,
                    sinceMs: Long,
                    untilMs: Long,
                ): List<RawSample> {
                    if (type == HcType.SLEEP_DURATION) throw HcPermissionException("sleep revoked")
                    return listOf(steps)
                }

                override suspend fun readChanges(
                    type: HcType,
                    token: String,
                ): HcChangesPage = HcChangesPage(emptyList(), token)

                override suspend fun initialToken(type: HcType): String = "init"
            }
        val cursors =
            mapOf(
                HcType.STEPS to HcCursorState.window(1_000L, untilMs = nowMs),
                HcType.SLEEP_DURATION to HcCursorState.window(1_000L, untilMs = nowMs),
            )

        val result = HcReadLoop(reader, clock).read(setOf(HcType.STEPS, HcType.SLEEP_DURATION), cursors)

        assertTrue("the granted type still yields its samples", result.samples.isNotEmpty())
        assertTrue(result.samples.all { it.hcType == HcType.STEPS })
        assertEquals(true, result.health[HcType.STEPS]?.permissionGranted)
        assertEquals(false, result.health[HcType.SLEEP_DURATION]?.permissionGranted)
        assertEquals(HcErrorClass.PERMISSION, result.health[HcType.SLEEP_DURATION]?.lastErrorClass)
        assertNull("a denied type keeps its cursor", result.newCursors[HcType.SLEEP_DURATION])
        assertTrue(result.newCursors.containsKey(HcType.STEPS))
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
                .afterRead(
                    HcTypeHealth(
                        lastErrorClass = HcErrorClass.PERMISSION,
                        lastErrorAtMs = 1_000L,
                        permissionGranted = false,
                    ),
                )
        assertEquals(HcErrorClass.PERMISSION, failed.lastErrorClass)
        assertEquals(false, failed.permissionGranted)

        val recovered =
            failed.afterRead(HcTypeHealth(lastSuccessAtMs = 2_000L, lastSuccessCursorMs = 2_000L))

        assertNull(recovered.lastErrorClass)
        assertNull(recovered.lastErrorAtMs)
        assertEquals(2_000L, recovered.lastSuccessAtMs)
        assertEquals(2_000L, recovered.lastSuccessCursorMs)
        assertEquals(true, recovered.permissionGranted)
    }

    /** Mirrors Health Connect's `InvalidChangesTokenException` simple name. */
    private class InvalidChangesTokenException : Exception()
}
