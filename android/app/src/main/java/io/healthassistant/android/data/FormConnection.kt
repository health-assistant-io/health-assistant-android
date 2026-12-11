package io.healthassistant.android.data

import io.healthassistant.bridge.BridgeClient
import io.healthassistant.shared.sync.MutationQueue

/** The queue/client seam a form uses to bind one patient. */
interface FormQueueFactory {
    fun clientFor(
        connectionId: String,
        activeClient: BridgeClient? = null,
    ): BridgeClient?

    fun forConnection(
        connectionId: String,
        activeClient: BridgeClient? = null,
    ): MutationQueue
}

/**
 * The patient a create/edit form writes for. The target is resolved once when
 * the screen opens and never re-read at submit time, so a connection switch
 * while the form is open cannot redirect the write to another patient.
 *
 * A screen opened from another patient's context supplies [resolve]'s
 * `targetConnectionId`; otherwise the active connection is captured.
 */
class FormConnection private constructor(
    val connectionId: String,
) {
    companion object {
        fun resolve(
            targetConnectionId: String?,
            activeConnectionId: String,
        ): FormConnection =
            FormConnection(
                targetConnectionId?.takeIf { it.isNotBlank() } ?: activeConnectionId,
            )
    }
}
