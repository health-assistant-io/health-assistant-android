package io.healthassistant.shared.source

import io.healthassistant.shared.healthconnect.HcType
import io.healthassistant.shared.healthconnect.RawSample
import io.healthassistant.shared.time.Clock
import io.healthassistant.shared.time.SystemClock

/**
 * Phase E stub [HealthDataSource] — the pluggable plugin path. Manual readings
 * no longer queue here: they are written through `MutationQueue.create("/sync")`
 * so they live in the durable outbox (BUG-012) and survive a process restart.
 * This source therefore stays registered as a source descriptor but never
 * yields samples (the durable outbox is the single queue).
 */
class ManualEntrySource : HealthDataSource {
    override val id = ID
    override val displayName = "Manual Entry"
    override val availableTypes = HcType.entries.toList()
    override val clock: Clock = SystemClock

    override suspend fun isAvailable(): Boolean = true

    override suspend fun read(
        types: Set<HcType>,
        cursors: Map<HcType, HcCursorState>,
    ): ReadResult = ReadResult(emptyList(), emptyMap())

    companion object {
        const val ID = "manual"
    }
}
