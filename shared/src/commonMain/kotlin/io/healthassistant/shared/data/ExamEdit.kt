package io.healthassistant.shared.data

import io.healthassistant.shared.sync.MutationOutcome

/**
 * W3.5.1 — the exam-edit kill-switch fallback. `PUT /examinations/{id}` is
 * gated by `BRIDGE_EXAM_UPDATE_ENABLED`; a flag-off deployment (or a core that
 * never shipped W3.0.2) answers 404 with the machine reason `feature_disabled`.
 * The app must hide the edit affordance and say why, never fail silently and
 * never retry a disabled route.
 */
enum class ExamEditState {
    UNKNOWN,
    AVAILABLE,
    DISABLED,
}

object ExamEdit {
    const val FEATURE_DISABLED = "feature_disabled"

    /** True for the bridge's flag-off answer (404 + reason), not a plain 404. */
    fun isFeatureDisabled(
        statusCode: Int?,
        message: String?,
    ): Boolean = statusCode == 404 && message?.contains(FEATURE_DISABLED, ignoreCase = true) == true

    /** Map an edit attempt to the UI availability state. A queued/sent edit is
     *  available; a disabled answer hides it for the rest of the session. */
    fun stateOf(outcome: MutationOutcome): ExamEditState =
        when (outcome) {
            is MutationOutcome.Sent, is MutationOutcome.Queued -> ExamEditState.AVAILABLE
            is MutationOutcome.Rejected ->
                if (isFeatureDisabled(outcome.statusCode, outcome.message)) {
                    ExamEditState.DISABLED
                } else {
                    ExamEditState.AVAILABLE
                }
            is MutationOutcome.Conflict, is MutationOutcome.RetryLater -> ExamEditState.UNKNOWN
        }

    /**
     * Classification for the startup probe: a harmless `PUT` with an empty body
     * answers **400** on a flag-on bridge (validation happens before the row is
     * loaded) and **404** on a flag-off bridge or one that never shipped the
     * route. Any 404 therefore hides the edit; only 2xx / non-404 refusals prove
     * it is live. An offline probe is [ExamEditState.UNKNOWN] (hidden until a
     * later probe succeeds).
     */
    fun probeStateOf(outcome: MutationOutcome): ExamEditState =
        when (outcome) {
            is MutationOutcome.Sent -> ExamEditState.AVAILABLE
            is MutationOutcome.Rejected ->
                if (outcome.statusCode == 404) ExamEditState.DISABLED else ExamEditState.AVAILABLE
            is MutationOutcome.Conflict -> ExamEditState.AVAILABLE
            is MutationOutcome.Queued, is MutationOutcome.RetryLater -> ExamEditState.UNKNOWN
        }
}
