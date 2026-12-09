package io.healthassistant.shared.source

import io.healthassistant.shared.healthconnect.HcType
import io.healthassistant.shared.healthconnect.RawSample
import kotlinx.coroutines.CancellationException

/**
 * Reads one Health Connect type over a bounded window. A thrown exception means
 * that type's read failed; the caller must not advance its cursor.
 */
fun interface HcReader {
    suspend fun read(
        type: HcType,
        sinceMs: Long,
        untilMs: Long,
    ): List<RawSample>
}

/** Injectable time source so the read loop is deterministic on the JVM. */
fun interface Clock {
    fun nowMs(): Long
}

/** PHI-free classification of a failed read. */
enum class HcErrorClass {
    PERMISSION,
    AUTH,
    TRANSIENT,
    PROTOCOL,
}

/**
 * Per-type sync health with no health values or document content.
 *
 * @param lastErrorClass the most recent failure class, or null if none seen.
 * @param lastSuccessCursorMs the cursor written on the last clean read.
 */
data class HcTypeHealth(
    val lastErrorClass: HcErrorClass? = null,
    val lastErrorAtMs: Long? = null,
    val lastSuccessAtMs: Long? = null,
    val lastSuccessCursorMs: Long? = null,
) {
    /** Merge this pass's [observed] state; a success clears the stored error. */
    fun afterRead(observed: HcTypeHealth): HcTypeHealth =
        if (observed.lastErrorClass != null) {
            HcTypeHealth(
                lastErrorClass = observed.lastErrorClass,
                lastErrorAtMs = observed.lastErrorAtMs ?: lastErrorAtMs,
                lastSuccessAtMs = lastSuccessAtMs,
                lastSuccessCursorMs = lastSuccessCursorMs,
            )
        } else {
            HcTypeHealth(
                lastErrorClass = null,
                lastErrorAtMs = null,
                lastSuccessAtMs = observed.lastSuccessAtMs ?: lastSuccessAtMs,
                lastSuccessCursorMs = observed.lastSuccessCursorMs ?: lastSuccessCursorMs,
            )
        }
}

/**
 * Pure cursor/state machine for a Health Connect read pass. A type's cursor
 * advances only when its read succeeds, so a revoked permission or transient
 * error retries the same window on the next pass. Failures of one type never
 * stop the others from advancing.
 */
class HcReadLoop(
    private val reader: HcReader,
    private val clock: Clock,
    private val stepMs: Long = STEP_MS,
) {
    suspend fun read(
        types: Set<HcType>,
        since: Map<HcType, Long>,
    ): ReadResult {
        val nowMs = clock.nowMs()
        val allSamples = mutableListOf<RawSample>()
        val newCursors = mutableMapOf<HcType, Long>()
        val health = mutableMapOf<HcType, HcTypeHealth>()

        for (type in types) {
            val sinceMs = since[type] ?: 0L
            val stepEnd = minOf(sinceMs + stepMs, nowMs)
            try {
                allSamples.addAll(reader.read(type, sinceMs, stepEnd))
                newCursors[type] = stepEnd
                health[type] = HcTypeHealth(lastSuccessAtMs = nowMs, lastSuccessCursorMs = stepEnd)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                health[type] = HcTypeHealth(lastErrorClass = classify(e), lastErrorAtMs = nowMs)
            }
        }
        return ReadResult(allSamples, newCursors, health)
    }

    companion object {
        const val STEP_MS = 24L * 60 * 60 * 1000

        fun classify(error: Throwable): HcErrorClass =
            when (error) {
                is HcPermissionException -> HcErrorClass.PERMISSION
                is HcAuthException -> HcErrorClass.AUTH
                is HcTransientException -> HcErrorClass.TRANSIENT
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
