package io.healthassistant.shared.source

import io.healthassistant.shared.healthconnect.HcType

/**
 * The persisted read cursor for one Health Connect type (W1.2).
 *
 * Record types read through `HealthConnectClient.getChanges` and carry an
 * opaque [changesToken]. Aggregate types (steps / distance / calories) have no
 * token: they walk a bounded time window from [windowMs]. [windowMs] is also
 * the *confirmed* watermark for a record type — the point a token or the last
 * successful walk reached — so an invalid token can resume there instead of
 * jumping to "now".
 *
 * [backfillUntilMs] is the target of an in-flight history import. A non-null
 * value means the type still has history to walk; `null` means it is caught up.
 *
 * This is deliberately distinct from the bridge `/changes` sync cursor
 * (`SyncPayload.cursor`): this cursor is on-device Health Connect only.
 */
data class HcCursorState(
    val changesToken: String? = null,
    val windowMs: Long? = null,
    val backfillUntilMs: Long? = null,
) {
    val isCaughtUp: Boolean get() = backfillUntilMs == null

    companion object {
        /** A bounded-walk cursor starting at [sinceMs] (optionally backfilling to [untilMs]). */
        fun window(sinceMs: Long, untilMs: Long? = null): HcCursorState =
            HcCursorState(windowMs = sinceMs, backfillUntilMs = untilMs)

        /** A confirmed change-token cursor; [confirmedMs] is the invalidation fallback. */
        fun token(token: String, confirmedMs: Long): HcCursorState =
            HcCursorState(changesToken = token, windowMs = confirmedMs)
    }
}

/**
 * Wall-clock guard for cursor math. A device clock that jumps forward by more
 * than [MAX_FORWARD_JUMP_MS] is clamped to the last confirmed watermark plus
 * [FORWARD_TOLERANCE_MS], so a jump cannot skip a read window or advance a
 * change-token fallback into the future.
 */
object HcClockSkew {
    const val MAX_FORWARD_JUMP_MS: Long = 24L * 60L * 60L * 1000L
    const val FORWARD_TOLERANCE_MS: Long = 5L * 60L * 1000L

    fun clampForwardJump(
        nowMs: Long,
        lastConfirmedMs: Long?,
    ): Long {
        if (lastConfirmedMs == null) return nowMs
        val jumpMs = nowMs - lastConfirmedMs
        return if (jumpMs > MAX_FORWARD_JUMP_MS) lastConfirmedMs + FORWARD_TOLERANCE_MS else nowMs
    }
}

/**
 * Wire-safe encoding for [HcCursorState] in DataStore.
 *
 * - `t:<confirmedMs>:<token>` — a caught-up record cursor. The token is the
 *   remainder after the second colon, so an opaque token containing a colon
 *   still round-trips.
 * - `b:<checkpointMs>:<backfillUntilMs>:<token>` — a record cursor in the
 *   middle of an import, carrying the token taken before the walk so the
 *   completion cannot skip changes made during the walk.
 * - `w:<sinceMs>:<untilMs>` — a walk cursor (blank until = caught up).
 *
 * A blank timestamp encodes a null value; the fallback is never "0".
 */
object HcCursorCodec {
    fun encode(state: HcCursorState): String =
        when {
            state.changesToken != null && state.backfillUntilMs != null ->
                "b:${state.windowMs ?: ""}:${state.backfillUntilMs}:${state.changesToken}"
            state.changesToken != null -> "t:${state.windowMs ?: ""}:${state.changesToken}"
            else -> "w:${state.windowMs ?: ""}:${state.backfillUntilMs ?: ""}"
        }

    fun decode(raw: String?): HcCursorState? {
        if (raw.isNullOrBlank()) return null
        return if (raw.startsWith("b:")) {
            val parts = raw.split(":", limit = 4)
            if (parts.size < 4) return null
            HcCursorState(
                changesToken = parts[3].ifBlank { null },
                windowMs = parts[1].toLongOrNull(),
                backfillUntilMs = parts[2].toLongOrNull(),
            )
        } else {
            val parts = raw.split(":", limit = 3)
            if (parts.size < 3) return null
            when (parts[0]) {
                "t" ->
                    HcCursorState(
                        changesToken = parts[2].ifBlank { null },
                        windowMs = parts[1].toLongOrNull(),
                    )
                "w" ->
                    HcCursorState(
                        windowMs = parts[1].toLongOrNull(),
                        backfillUntilMs = parts[2].toLongOrNull(),
                    )
                else -> null
            }
        }
    }

    /**
     * One-time migration of the pre-W1.2 `Map<HcType, Long>` cursor store: an
     * old timestamp becomes "resume the walk from this time", so the first
     * read after upgrade re-reads from the stored point and never loses data.
     * A state already present for a type wins over its legacy value.
     */
    fun migrateLegacy(
        legacy: Map<HcType, Long>,
        current: Map<HcType, HcCursorState>,
    ): Map<HcType, HcCursorState> {
        val migrated = legacy.mapValues { (_, epochMs) -> HcCursorState.window(epochMs) }
        return migrated + current
    }
}
