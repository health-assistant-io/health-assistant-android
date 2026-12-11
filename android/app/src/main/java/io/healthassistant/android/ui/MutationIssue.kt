package io.healthassistant.android.ui

import androidx.annotation.StringRes
import io.healthassistant.android.R

/** Why a queued mutation did not land (BUG-012). The screens map these to
 *  localized copy so a failed mutation is never silently dropped. */
enum class MutationIssue {
    CONFLICT,
    REJECTED,
    NEEDS_CONNECTION,
    FEATURE_DISABLED,
}

@StringRes
fun MutationIssue.messageRes(): Int =
    when (this) {
        MutationIssue.CONFLICT -> R.string.mutation_conflict
        MutationIssue.REJECTED -> R.string.mutation_rejected
        MutationIssue.NEEDS_CONNECTION -> R.string.mutation_needs_connection
        MutationIssue.FEATURE_DISABLED -> R.string.mutation_feature_disabled
    }
