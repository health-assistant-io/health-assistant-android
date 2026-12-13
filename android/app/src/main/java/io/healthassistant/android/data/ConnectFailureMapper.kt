package io.healthassistant.android.data

import io.healthassistant.bridge.BridgeException
import io.healthassistant.shared.onboarding.ConnectFailureClassifier
import io.healthassistant.shared.onboarding.ConnectFailureReason

/**
 * Turns a failed connect probe into a user-facing [ConnectFailureReason]:
 * walks the exception cause chain for the most specific transport type and
 * reads an HTTP status from a [BridgeException] when no explicit status was
 * observed. Pure — the screen owns the copy, the log keeps the raw detail.
 */
internal object ConnectFailureMapper {
    private const val MAX_CAUSE_DEPTH = 10

    fun classify(
        baseUrl: String,
        throwable: Throwable? = null,
        httpStatus: Int? = null,
        cleartextPermitted: Boolean = false,
    ): ConnectFailureReason {
        val chain =
            throwable
                ?.let { error -> generateSequence(error) { it.cause }.take(MAX_CAUSE_DEPTH).toList() }
                .orEmpty()
        val status = httpStatus ?: chain.filterIsInstance<BridgeException>().firstOrNull()?.statusCode
        return ConnectFailureClassifier.classify(
            urlScheme = ConnectFailureClassifier.schemeOf(baseUrl),
            exceptionTypes = chain.map { it::class.java.simpleName },
            httpStatus = status,
            cleartextPermitted = cleartextPermitted,
        )
    }
}
