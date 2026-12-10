package io.healthassistant.shared.source

import io.healthassistant.shared.healthconnect.HcType
import io.healthassistant.shared.healthconnect.RawSample
import io.healthassistant.shared.time.Clock
import io.healthassistant.shared.time.SystemClock

/**
 * A pluggable on-device health data source. Health Connect is the first
 * implementation; future sources (Fitbit, Withings, manual entry) implement
 * this and register in a `SourceRegistry`. Pure-Kotlin + JVM-testable with
 * fakes — no Android dependency.
 */
interface HealthDataSource {

    /** Stable id for storage + logging ("health_connect", "withings", …). */
    val id: String

    /** Time source used for cursor timestamps; injection keeps reads deterministic in tests. */
    val clock: Clock

    /** Human-readable name for the UI. */
    val displayName: String

    /** The data types this source can provide. */
    val availableTypes: List<HcType>

    /** Is the source installed and ready to read (provider present)? */
    suspend fun isAvailable(): Boolean

    /** The richer ready/blocked state; defaults to provider availability. */
    suspend fun availability(): HcAvailability = if (isAvailable()) HcAvailability.AVAILABLE else HcAvailability.NO_PROVIDER

    /**
     * Read samples of the given [types] since their per-type cursor.
     * @param types the enabled types to read.
     * @param since per-type epoch-ms cursor (last successful read); missing = read from epoch.
     * @return the samples + the updated per-type cursors (= now, per type that was read).
     */
    suspend fun read(types: Set<HcType>, since: Map<HcType, Long>): ReadResult
}

/** Result of a [HealthDataSource.read] call. */
data class ReadResult(
    val samples: List<RawSample>,
    val newCursors: Map<HcType, Long>,
    /** Per-type sync health for the read that produced this result. */
    val health: Map<HcType, HcTypeHealth> = emptyMap(),
)

/** A JVM-testable fake [HealthDataSource] for unit tests + shared-layer wiring. */
class FakeHealthDataSource(
    override val id: String = "fake",
    override val displayName: String = "Fake Source",
    override val availableTypes: List<HcType> = HcType.entries.toList(),
    private val available: Boolean = true,
    private val samplesByType: Map<HcType, List<RawSample>> = emptyMap(),
    override val clock: Clock = SystemClock,
) : HealthDataSource {

    var readCalls: List<Pair<Set<HcType>, Map<HcType, Long>>> = emptyList()
        private set

    override suspend fun isAvailable(): Boolean = available

    override suspend fun read(types: Set<HcType>, since: Map<HcType, Long>): ReadResult {
        readCalls = readCalls + (types to since)
        val now = clock.nowMs()
        val samples = types.flatMap { samplesByType[it] ?: emptyList() }
        val cursors = types.associateWith { now }
        return ReadResult(samples, cursors)
    }
}
