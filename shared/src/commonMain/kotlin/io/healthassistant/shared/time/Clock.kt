package io.healthassistant.shared.time

/** Injectable wall-clock in epoch milliseconds, so time-dependent logic is deterministic in tests. */
fun interface Clock {
    fun nowMs(): Long
}

/** The real clock, backed by the multiplatform [kotlin.time.Clock]. */
object SystemClock : Clock {
    override fun nowMs(): Long = kotlin.time.Clock.System.now().toEpochMilliseconds()
}
