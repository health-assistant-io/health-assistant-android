package io.healthassistant.android.ui

import androidx.annotation.StringRes
import io.healthassistant.android.R
import io.healthassistant.shared.onboarding.ConnectFailureReason

/** One user-facing string per [ConnectFailureReason]; the raw exception
 *  detail never reaches the screen. */
@StringRes
internal fun ConnectFailureReason.messageRes(): Int =
    when (this) {
        ConnectFailureReason.CleartextHttp -> R.string.onboarding_error_cleartext
        ConnectFailureReason.TlsNotTrusted -> R.string.onboarding_error_tls
        ConnectFailureReason.Unreachable -> R.string.onboarding_error_unreachable
        ConnectFailureReason.SecretRejected -> R.string.onboarding_error_secret
        ConnectFailureReason.ServerError -> R.string.onboarding_error_server
        ConnectFailureReason.Unknown -> R.string.onboarding_error_unknown
    }
