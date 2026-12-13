package io.healthassistant.android.data

import android.os.Process
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import java.util.Collections

/**
 * The cold-start budget for time-to-first-content on the Home tab: process
 * start to the first cache read completing. It is a *device-class* figure, not
 * a promise. Measured on a POCO X3: the Keystore read is ~0-1 ms and SQLCipher's
 * first open (PBKDF2 inside `PRAGMA key`) ~620 ms; the remaining interval is the
 * first Home cache reads. The budget stays as the recorded ceiling until the
 * re-aimed instrumentation gives a stable new figure.
 */
internal const val STARTUP_BUDGET_MS = 4_000L

/**
 * Monotonic phase timing for the startup path, offset from process start, in
 * the order the phases completed. Pure (caller-supplied clock and origin) so
 * the budget arithmetic is JVM-tested with a fake clock; Android supplies
 * `SystemClock.elapsedRealtime` and `Process.getStartElapsedRealtime`. Marks
 * may come from the main thread and the warm-up coroutine.
 */
internal class StartupTrace(
    private val clock: () -> Long,
    private val origin: Long = Process.getStartElapsedRealtime(),
) {
    private val marks = Collections.synchronizedList(mutableListOf<Pair<String, Long>>())

    fun mark(label: String) {
        marks += label to (clock() - origin)
    }

    fun phases(): List<Pair<String, Long>> = marks.toList().sortedBy { it.second }

    /**
     * Consecutive phase durations, in completion order. The first mark is
     * measured from process start (offset 0), so the list sums to the time to
     * the last phase. Pure; the JVM test drives it with a fake clock.
     */
    fun breakdown(): List<Pair<String, Long>> {
        var previous = 0L
        return phases().map { (label, atMs) ->
            val duration = (atMs - previous).coerceAtLeast(0L)
            previous = atMs
            label to duration
        }
    }

    /**
     * Process-relative time to the measured boundary: `first-content` when it
     * has been reached, otherwise the last mark. The budget is defined for
     * first content, so a later `sync-done` must not turn a met budget into a
     * false overrun.
     */
    fun totalMs(): Long =
        phases().lastOrNull { (label, _) -> label == "first-content" }?.second
            ?: phases().maxOfOrNull { it.second }
            ?: 0L

    fun overBudget(): Boolean = totalMs() > STARTUP_BUDGET_MS

    /**
     * Emits the breakdown. Every phase duration is logged on every launch (the
     * labels are fixed and carry no values or identities); a release build needs
     * the same first-content boundary as a debug build to be measured on a field
     * device. An over-budget run also warns.
     */
    fun log(tag: String = TAG) {
        breakdown().forEach { (label, durationMs) -> Log.i(tag, "phase $label ${durationMs}ms") }
        if (overBudget()) {
            Log.w(tag, "startup reached ${totalMs()}ms (first-content budget ${STARTUP_BUDGET_MS}ms)")
        }
    }

    /**
     * Emits the whole breakdown once for a milestone (`first-content`, the
     * `sync-*` transitions, or the watchdog), so a release field run shows where
     * the time after `db-open` went. [FlushOnce] keeps it to one emission per
     * label.
     */
    fun flush(label: String) {
        if (!flushOnce.register(label)) return
        breakdown().forEach { (phase, durationMs) -> Log.i(TAG, "flush@$label phase $phase ${durationMs}ms") }
        Log.i(TAG, "flush@$label total ${totalMs()}ms")
        if (overBudget()) {
            Log.w(TAG, "startup reached ${totalMs()}ms (first-content budget ${STARTUP_BUDGET_MS}ms)")
        }
    }

    private val flushOnce = FlushOnce()

    companion object {
        private const val TAG = "HAStartup"

        @Volatile
        private var active: StartupTrace? = null

        fun install(trace: StartupTrace) {
            active = trace
        }

        /** Records a [markProcessPhase] label on the active trace and flushes it
         *  if it is a milestone. No-op before the trace is installed. */
        fun record(label: String) {
            val trace = active ?: return
            trace.mark(label)
            trace.flush(label)
        }
    }
}

/** How long the startup watchdog waits before flushing a breakdown when
 *  `first-content` never arrives (a stalled cache must be visible). */
internal const val STARTUP_FLUSH_TIMEOUT_MS = STARTUP_BUDGET_MS + 2_000L

/** The milestone labels whose first occurrence flushes the full breakdown. */
internal val STARTUP_FLUSH_LABELS =
    setOf("first-content", "sync-start", "sync-skipped", "sync-done", "watchdog")

/** The one-emission-per-label gate, pure so the JVM test does not need `Log`. */
internal class FlushOnce(
    private val labels: Set<String> = STARTUP_FLUSH_LABELS,
) {
    private val flushed = mutableSetOf<String>()

    @Synchronized
    fun register(label: String): Boolean {
        if (label !in labels) return false
        if (label == "watchdog" && "first-content" in flushed) return false
        return flushed.add(label)
    }
}

/**
 * Marks a launch phase from anywhere in the app, offset from process start, so
 * the breakdown lines up with `am start -W` and logcat. Always logged: the
 * label is fixed and carries no values, and a release build needs the same
 * first-content boundary as a debug build to be measured on a field device.
 * Milestones also flush the full breakdown (see [StartupTrace.flush]).
 */
internal fun markProcessPhase(label: String) {
    val atMs = SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()
    Log.i("HAStartup", "$label at ${atMs}ms")
    StartupTrace.record(label)
}

/**
 * Marks the subscription and the first emission of a cache flow, so the gap
 * between `db-open` and `first-content` is attributed to a specific query and
 * to the deserialisation that follows it. The label is fixed and carries no
 * data.
 */
internal fun <T> Flow<T>.markFirstEmission(label: String): Flow<T> {
    var emitted = false
    return onStart { markProcessPhase("$label-sub") }
        .onEach {
            if (!emitted) {
                emitted = true
                markProcessPhase("$label")
            }
        }
}

/**
 * Forces the encrypted (SQLCipher) database open on the calling thread, so the
 * Keystore passphrase and SQLCipher's keying are paid off the main thread and
 * before the first Home query. Never throws: a failed warm-open is retried by
 * the first real query, and [trace] records the outcome against the budget.
 *
 * @return true when the database is open.
 */
internal fun warmCache(
    open: () -> Unit,
    trace: StartupTrace,
): Boolean =
    runCatching { open() }
        .onSuccess { trace.mark("db-open") }
        .onFailure { trace.mark("db-open-failed:${it.javaClass.simpleName}") }
        .isSuccess
