package io.healthassistant.android.data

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
