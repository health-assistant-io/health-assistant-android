package io.healthassistant.android.ui

import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import io.healthassistant.android.data.FormQueueFactory
import io.healthassistant.bridge.BridgeClient
import io.healthassistant.shared.sync.InMemoryOutboxStore
import io.healthassistant.shared.sync.MutationQueue
import io.healthassistant.shared.sync.SendResult
import io.healthassistant.shared.sync.SyncSender
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The form's route captures its patient on first composition. Re-composing the
 * same screen with another active client must not rebuild the queue or change
 * the target, so a create started for A stays A.
 */
@RunWith(RobolectricTestRunner::class)
class FormConnectionScopeTest {
    @get:Rule
    val composeRule = createComposeRule()

    private object NoopSender : SyncSender {
        override suspend fun send(
            method: String,
            path: String,
            body: ByteArray,
        ): SendResult = SendResult.Transient(503)
    }

    private class FakeFactory : FormQueueFactory {
        val requested = mutableListOf<String>()

        override fun clientFor(
            connectionId: String,
            activeClient: BridgeClient?,
        ): BridgeClient? = activeClient

        override fun forConnection(
            connectionId: String,
            activeClient: BridgeClient?,
        ): MutationQueue {
            requested += connectionId
            return MutationQueue(
                InMemoryOutboxStore(),
                NoopSender,
                idGenerator = { connectionId },
                clock = { 0L },
                connectionId = connectionId,
            )
        }
    }

    @Test
    fun `a switch after the form opens keeps the first patient and queue`() {
        val factory = FakeFactory()
        val clientA = BridgeClient("http://localhost", "conn-a")
        val clientB = BridgeClient("http://localhost", "conn-b")
        val active = mutableStateOf(clientA)
        var observedTarget: String? = null
        var observedQueue: String? = null

        composeRule.setContent {
            val scope = rememberFormConnection(active.value, factory)
            SideEffect {
                observedTarget = scope.connectionId
                observedQueue = scope.queue.connectionId
            }
        }
        composeRule.waitForIdle()
        assertEquals("conn-a", observedTarget)

        composeRule.runOnIdle { active.value = clientB }
        composeRule.waitForIdle()

        assertEquals("the open form still targets A", "conn-a", observedTarget)
        assertEquals("the queue is never rebuilt for B", "conn-a", observedQueue)
        assertEquals("the queue was built exactly once for A", listOf("conn-a"), factory.requested)
    }
}
