package io.healthassistant.shared.source

import io.healthassistant.shared.healthconnect.HcType
import io.healthassistant.shared.healthconnect.RawSample
import io.healthassistant.shared.time.Clock
import kotlinx.coroutines.CancellationException

/** One page from a Health Connect `getChanges` call; deletions are dropped by the adapter. */
data class HcChangesPage(
    val samples: List<RawSample>,
    val nextToken: String?,
    val hasMore: Boolean = false,
)

/**
 * Bounded-window read for aggregate and backfill reads.
 *
 * @param type the type to read.
 * @param sinceMs window start (inclusive).
 * @param untilMs window end (exclusive).
 * @return the samples in the window.
 */
fun interface HcWindowReader {
    suspend fun read(
        type: HcType,
        sinceMs: Long,
        untilMs: Long,
    ): List<RawSample>
}

/**
 * Reads one Health Connect type: a record type through its opaque change token,
 * or any type through a bounded time window. A thrown exception means that
 * type's read failed; the caller must not advance its cursor.
 */
interface HcReader {
    suspend fun readWindow(
        type: HcType,
        sinceMs: Long,
        untilMs: Long,
    ): List<RawSample>

    /** Drain one `getChanges` page; throws [HcInvalidTokenException] on an expired token. */
    suspend fun readChanges(
        type: HcType,
        token: String,
    ): HcChangesPage

    /** Obtain a fresh `getChanges` token positioned at "now" for [type]. */
    suspend fun initialToken(type: HcType): String
}

/** The Health Connect change token expired or was invalidated. */
class HcInvalidTokenException(
    message: String? = null,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * True when [this] or any cause is Health Connect's `InvalidChangesToken`.
 * The platform exception is wrapped by some client versions, so the adapter
 * must inspect the whole cause chain to resume from the confirmed watermark
 * instead of retrying the dead token forever.
 */
fun Throwable.isInvalidChangesToken(): Boolean {
    var current: Throwable? = this
    var depth = 0
    while (current != null && depth < MAX_CAUSE_DEPTH) {
        if (current::class.simpleName?.contains("InvalidChangesToken") == true) return true
        current = current.cause
        depth++
    }
    return false
}

private const val MAX_CAUSE_DEPTH = 8

/** One page of a paginated read; [nextToken] is null when the last page is in. */
data class HcPage<T>(
    val items: List<T>,
    val nextToken: String?,
)

/**
 * The read hit its page cap while pages remain. The caller must not advance its
 * cursor: the unseen pages would otherwise be skipped silently.
 */
class HcPageLimitException(
    val maxPages: Int,
) : Exception("page cap ($maxPages) reached with more pages remaining")

/**
 * Reads pages until [nextToken] is null, or throws [HcPageLimitException] when
 * [maxPages] is exhausted with pages still remaining — never returns a partial
 * page set.
 */
suspend fun <T> readAllPages(
    maxPages: Int,
    readPage: suspend (String?) -> HcPage<T>,
): List<T> {
    val items = mutableListOf<T>()
    var token: String? = null
    var pages = 0
    do {
        val page = readPage(token)
        items.addAll(page.items)
        token = page.nextToken
        pages++
    } while (token != null && pages < maxPages)
    if (token != null) throw HcPageLimitException(maxPages)
    return items
}

/** PHI-free classification of a failed read. */
enum class HcErrorClass {
    PERMISSION,
    AUTH,
    TRANSIENT,
    PROTOCOL,
    PAGE_LIMIT,
}

/**
 * Per-type sync health with no health values or document content.
 *
 * @param lastErrorClass the most recent failure class, or null if none seen.
 * @param lastSuccessCursorMs the watermark written on the last clean read.
 * @param permissionGranted per-type read-permission state: true after a clean
 *   read, false after a permission failure, null when no read has established it.
 */
data class HcTypeHealth(
    val lastErrorClass: HcErrorClass? = null,
    val lastErrorAtMs: Long? = null,
    val lastSuccessAtMs: Long? = null,
    val lastSuccessCursorMs: Long? = null,
    val permissionGranted: Boolean? = null,
) {
    /** Merge this pass's [observed] state; a success clears the stored error. */
    fun afterRead(observed: HcTypeHealth): HcTypeHealth {
        val permission =
            observed.permissionGranted
                ?: if (observed.lastErrorClass == null) true else permissionGranted
        return if (observed.lastErrorClass != null) {
            HcTypeHealth(
                lastErrorClass = observed.lastErrorClass,
                lastErrorAtMs = observed.lastErrorAtMs ?: lastErrorAtMs,
                lastSuccessAtMs = lastSuccessAtMs,
                lastSuccessCursorMs = lastSuccessCursorMs,
                permissionGranted = permission,
            )
        } else {
            HcTypeHealth(
                lastErrorClass = null,
                lastErrorAtMs = null,
                lastSuccessAtMs = observed.lastSuccessAtMs ?: lastSuccessAtMs,
                lastSuccessCursorMs = observed.lastSuccessCursorMs ?: lastSuccessCursorMs,
                permissionGranted = permission,
            )
        }
    }
}

/** Bounds for one read pass: how many windows/pages and how long it may run. */
data class HcReadConfig(
    /**
     * Size of one bounded sub-read for record backfill. Aggregates always walk
     * [DAY_MS] so each Health Connect aggregate call lands on one local day.
     */
    val windowStepMs: Long = 30L * DAY_MS,
    /** Max bounded windows per type per pass (96 × 1 d covers the 90-day import). */
    val maxWindowPasses: Int = 96,
    /** Max `getChanges` pages per type per pass. */
    val maxChangePages: Int = 20,
    /** Wall-clock budget for one `read()` call (minutes per pass). */
    val passBudgetMs: Long = 2L * 60L * 1000L,
    /** First-run window when no cursor exists (the 7-day sync default). */
    val initialWindowMs: Long = 7L * DAY_MS,
) {
    companion object {
        const val DAY_MS = 24L * 60L * 60L * 1000L
    }
}

/** True when [type] is an aggregate read and therefore always walks a bounded window. */
val HcType.usesBoundedWalk: Boolean
    get() = this == HcType.STEPS || this == HcType.DISTANCE || this == HcType.CALORIES

/**
 * Pure cursor/state machine for a Health Connect read pass.
 *
 * Record types advance an opaque `getChanges` token; aggregate types walk a
 * bounded window. An invalid token resumes from the *last confirmed* watermark
 * ([HcCursorState.windowMs]) — never from "now" — then re-establishes a token.
 * A type's cursor advances only when its read succeeds, so a revoked permission
 * or transient error retries the same window on the next pass.
 */
class HcReadLoop(
    private val reader: HcReader,
    private val clock: Clock,
    private val config: HcReadConfig = HcReadConfig(),
) {
    suspend fun read(
        types: Set<HcType>,
        cursors: Map<HcType, HcCursorState>,
    ): ReadResult {
        val startedAtMs = clock.nowMs()
        val budgetEndMs = startedAtMs + config.passBudgetMs
        val allSamples = mutableListOf<RawSample>()
        val newCursors = mutableMapOf<HcType, HcCursorState>()
        val health = mutableMapOf<HcType, HcTypeHealth>()
        val caughtUp = mutableMapOf<HcType, Boolean>()

        for (type in types) {
            val persisted = cursors[type]
            val state = persisted ?: defaultState(type, startedAtMs)
            val clampedNowMs = HcClockSkew.clampForwardJump(startedAtMs, persisted?.windowMs)
            try {
                val outcome = readType(type, state, clampedNowMs, startedAtMs, budgetEndMs)
                allSamples.addAll(outcome.samples)
                newCursors[type] = outcome.state
                caughtUp[type] = outcome.caughtUp
                val watermark = outcome.state.windowMs ?: startedAtMs
                health[type] =
                    HcTypeHealth(
                        lastSuccessAtMs = startedAtMs,
                        lastSuccessCursorMs = watermark,
                        permissionGranted = true,
                    )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val errorClass = classify(e)
                caughtUp[type] = false
                health[type] =
                    HcTypeHealth(
                        lastErrorClass = errorClass,
                        lastErrorAtMs = startedAtMs,
                        permissionGranted = if (errorClass == HcErrorClass.PERMISSION) false else null,
                    )
            }
        }
        return ReadResult(allSamples, newCursors, health, caughtUp)
    }

    private fun defaultState(
        type: HcType,
        nowMs: Long,
    ): HcCursorState = HcCursorState.window((nowMs - config.initialWindowMs).coerceAtLeast(0L))

    private data class Outcome(
        val samples: List<RawSample>,
        val state: HcCursorState,
        val caughtUp: Boolean,
    )

    private suspend fun readType(
        type: HcType,
        initialState: HcCursorState,
        clampedNowMs: Long,
        realNowMs: Long,
        budgetEndMs: Long,
    ): Outcome {
        val samples = mutableListOf<RawSample>()
        var state = initialState

        if (!type.usesBoundedWalk && state.changesToken != null && state.backfillUntilMs == null) {
            var pages = 0
            while (pages < config.maxChangePages && clock.nowMs() < budgetEndMs) {
                val token = state.changesToken ?: break
                val page =
                    try {
                        reader.readChanges(type, token)
                    } catch (e: HcInvalidTokenException) {
                        state = HcCursorState.window(state.windowMs ?: 0L)
                        break
                    }
                samples.addAll(page.samples)
                pages++
                val confirmed = minOf(clock.nowMs(), clampedNowMs).coerceAtLeast(state.windowMs ?: 0L)
                val next = page.nextToken
                if (next == null) {
                    // The drain ended without a continuation token. Resume from the
                    // last confirmed watermark instead of keeping the dead token.
                    return Outcome(samples, HcCursorState.window(confirmed), caughtUp = true)
                }
                state = HcCursorState.token(next, confirmed)
                if (!page.hasMore) return Outcome(samples, state, caughtUp = true)
            }
            if (state.changesToken != null) {
                return Outcome(samples, state, caughtUp = false)
            }
        }

        var cursorMs = state.windowMs ?: (realNowMs - config.initialWindowMs).coerceAtLeast(0L)
        // Aggregates may walk to the real wall clock (an over-read is safe); a
        // record type walks only to the skew-clamped instant, so a forward
        // clock jump cannot advance its fallback past a real window.
        val walkLimitMs =
            state.backfillUntilMs
                ?: if (type.usesBoundedWalk) realNowMs else clampedNowMs
        if (cursorMs > walkLimitMs) cursorMs = walkLimitMs
        // Take the token before the walk and keep it across import passes: the
        // walk then covers the token's start and every later change is replayed.
        // Known sub-millisecond hole: the token is fetched after the walk limit
        // while the walk stops there, so a record upserted inside that instant
        // is read by neither this pass's walk nor the next token drain.
        val postWalkToken =
            if (type.usesBoundedWalk) {
                null
            } else {
                state.changesToken ?: reader.initialToken(type)
            }
        val windowStepMs = if (type.usesBoundedWalk) HcReadConfig.DAY_MS else config.windowStepMs
        var passes = 0
        while (passes < config.maxWindowPasses && clock.nowMs() < budgetEndMs && cursorMs < walkLimitMs) {
            val windowEnd = minOf(cursorMs + windowStepMs, walkLimitMs)
            samples.addAll(reader.readWindow(type, cursorMs, windowEnd))
            cursorMs = windowEnd
            passes++
        }
        val reachedTarget = cursorMs >= walkLimitMs
        val updated =
            when {
                !reachedTarget ->
                    HcCursorState(
                        changesToken = postWalkToken,
                        windowMs = cursorMs,
                        backfillUntilMs = state.backfillUntilMs ?: walkLimitMs,
                    )
                type.usesBoundedWalk -> HcCursorState.window(cursorMs)
                else -> HcCursorState.token(postWalkToken!!, cursorMs)
            }
        return Outcome(samples, updated, reachedTarget)
    }

    companion object {
        fun classify(error: Throwable): HcErrorClass =
            when (error) {
                is HcPermissionException -> HcErrorClass.PERMISSION
                is HcAuthException -> HcErrorClass.AUTH
                is HcTransientException -> HcErrorClass.TRANSIENT
                is HcPageLimitException -> HcErrorClass.PAGE_LIMIT
                else -> HcErrorClass.PROTOCOL
            }
    }
}

/** Signals a missing or revoked permission; classified as [HcErrorClass.PERMISSION]. */
class HcPermissionException(
    message: String? = null,
    cause: Throwable? = null,
) : Exception(message, cause)

/** Signals an authentication failure from a reader; classified as [HcErrorClass.AUTH]. */
class HcAuthException(
    message: String? = null,
    cause: Throwable? = null,
) : Exception(message, cause)

/** Signals a retryable I/O failure; classified as [HcErrorClass.TRANSIENT]. */
class HcTransientException(
    message: String? = null,
    cause: Throwable? = null,
) : Exception(message, cause)
