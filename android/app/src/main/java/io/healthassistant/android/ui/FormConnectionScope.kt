package io.healthassistant.android.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import io.healthassistant.android.data.FormConnection
import io.healthassistant.android.data.MutationQueueProvider
import io.healthassistant.bridge.BridgeClient
import io.healthassistant.shared.sync.MutationQueue

/** The client and queue bound to the patient a form was opened for. */
class FormConnectionScope(
    val connectionId: String,
    val client: BridgeClient,
    val queue: MutationQueue,
)

/**
 * Captures the form's target patient on first composition and keeps it for the
 * whole screen lifetime. The queue stamps that connection on every create/edit
 * row, and the reads use the same client, so a switch to another patient while
 * the form is open cannot mix the two.
 */
@Composable
fun rememberFormConnection(
    client: BridgeClient,
    queueProvider: MutationQueueProvider,
    targetConnectionId: String? = null,
): FormConnectionScope {
    val target = remember { FormConnection.resolve(targetConnectionId, client.integrationId) }
    return remember(target) {
        FormConnectionScope(
            connectionId = target.connectionId,
            client = queueProvider.clientFor(target.connectionId, client) ?: client,
            queue = queueProvider.forConnection(target.connectionId, client),
        )
    }
}
