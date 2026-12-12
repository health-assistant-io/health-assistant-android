package io.healthassistant.android.data

import android.os.Process
import android.os.SystemClock
import android.util.Log
import io.healthassistant.android.BuildConfig
import java.util.Collections

/**
 * The cold-start budget for time-to-first-content on the Home tab: process
 * start to the first cache read completing. It is a *device-class* figure, not
 * a promise: SQLCipher's first open prices it (measured ~2.0 s on a POCO X3,
 * ~0.4 s on the API 37 emulator) on top of the local reads and Compose, so the
 * device check records an overrun as a measurement instead of failing on it.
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

    fun totalMs(): Long = phases().maxOfOrNull { it.second } ?: 0L

    fun overBudget(): Boolean = totalMs() > STARTUP_BUDGET_MS

    /**
     * Emits the breakdown: every phase is logged in debug (the maintainer's
     * measurement), while a release build only warns when the cache misses the
     * budget. Never logs values or identities.
     */
    fun log(tag: String = TAG) {
        if (BuildConfig.DEBUG) {
            phases().forEach { (label, atMs) -> Log.i(tag, "$label at ${atMs}ms") }
        }
        if (overBudget()) {
            Log.w(tag, "startup reached ${totalMs()}ms (first-content budget ${STARTUP_BUDGET_MS}ms)")
        }
    }

    companion object {
        private const val TAG = "HAStartup"
    }
}

/**
 * Marks a launch phase from anywhere in the app, offset from process start, so
 * the breakdown lines up with `am start -W` and logcat. Debug builds only.
 */
internal fun markProcessPhase(label: String) {
    if (!BuildConfig.DEBUG) return
    val atMs = SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()
    Log.i("HAStartup", "$label at ${atMs}ms")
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
