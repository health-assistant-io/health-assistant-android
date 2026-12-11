package io.healthassistant.android.chat

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.healthassistant.shared.chat.ChatCitationTarget
import io.healthassistant.shared.chat.ChatCitationWire
import io.healthassistant.shared.chat.ChatTaskWire
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ChatScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val json = Json { ignoreUnknownKeys = true }

    private fun render(
        state: ChatUiState,
        onResolve: (ChatTaskWire, Map<String, JsonElement>) -> Unit = { _, _ -> },
        onDismiss: (ChatTaskWire) -> Unit = {},
        onOpenWebApp: () -> Unit = {},
        onOpenCitation: (ChatCitationTarget) -> Unit = {},
    ) {
        composeRule.setContent {
            ChatScreen(
                state = state,
                onBack = {},
                onDraftChange = {},
                onSend = {},
                onCancel = {},
                onNewChat = {},
                onOpenSession = {},
                onRename = {},
                onResolveReadOnly = onResolve,
                onDismissReadOnly = onDismiss,
                onOpenWebApp = onOpenWebApp,
                onOpenCitation = onOpenCitation,
                onStartRecording = {},
                onStopRecording = {},
            )
        }
    }

    @Test
    fun `tokens citations and a tappable citation render`() {
        var opened: ChatCitationTarget? = null
        render(
            ChatUiState(
                messages =
                    listOf(
                        ChatMessageUi(
                            id = "m1",
                            role = "assistant",
                            text = "Your LDL is 3.9 mmol/L.",
                            citations = listOf(ChatCitationWire(source = "get_biomarkers")),
                        ),
                    ),
            ),
            onOpenCitation = { opened = it },
        )

        composeRule.onNodeWithText("Your LDL is 3.9 mmol/L.").assertIsDisplayed()
        composeRule.onNodeWithText("get_biomarkers").assertIsDisplayed().performClick()
        assertEquals(ChatCitationTarget.BIOMARKERS, opened)
    }

    @Test
    fun `an unknown citation source is inert`() {
        var opened: ChatCitationTarget? = null
        render(
            ChatUiState(
                messages =
                    listOf(
                        ChatMessageUi(
                            id = "m1",
                            role = "assistant",
                            text = "Done.",
                            citations = listOf(ChatCitationWire(source = "run_shell")),
                        ),
                    ),
            ),
            onOpenCitation = { opened = it },
        )

        composeRule.onNodeWithText("run_shell").assertIsDisplayed()
        assertEquals("an unknown tool never navigates", null, opened)
    }

    @Test
    fun `read-only card renders questions and resolves with answers`() {
        val task = readTask()
        var resolved: Pair<ChatTaskWire, Map<String, JsonElement>>? = null
        render(
            state = ChatUiState(activeSessionId = "s-1", messages = listOf(assistantWith(task))),
            onResolve = { card, answers -> resolved = card to answers },
        )

        composeRule.onNodeWithText("Last 7 days").performClick()
        composeRule.onNodeWithText("Send answers").performClick()

        assertEquals("p-ask", resolved?.first?.proposalId)
        assertEquals("7d", (resolved?.second?.get("q1") as? kotlinx.serialization.json.JsonPrimitive)?.content)
    }

    @Test
    fun `write card is a preview with only the web hand-off`() {
        var opened = 0
        render(
            state = ChatUiState(activeSessionId = "s-1", messages = listOf(assistantWith(writeTask()))),
            onOpenWebApp = { opened++ },
        )

        composeRule.onNodeWithText("Add atorvastatin").assertIsDisplayed()
        composeRule.onAllNodesWithText("Send answers").fetchSemanticsNodes().let {
            assertTrue("a write card must not offer a bridge resolve action", it.isEmpty())
        }
        composeRule.onNodeWithText("Open in the web app").performClick()
        assertEquals(1, opened)
    }

    @Test
    fun `every resolved card state renders without an action`() {
        val confirmed = writeTask().copy(status = "confirmed")
        render(
            state =
                ChatUiState(
                    activeSessionId = "s-1",
                    messages = listOf(assistantWith(confirmed)),
                ),
        )

        composeRule.onAllNodesWithText("Confirmed").fetchSemanticsNodes().let {
            assertTrue("the resolved state is visible", it.isNotEmpty())
        }
        composeRule.onAllNodesWithText("Open in the web app").fetchSemanticsNodes().let {
            assertTrue("a resolved card has no action", it.isEmpty())
        }
    }

    @Test
    fun `malicious model text renders inert`() {
        render(
            ChatUiState(
                messages =
                    listOf(
                        ChatMessageUi(
                            id = "m1",
                            role = "assistant",
                            text = "[click](javascript:alert(1)) <script>alert(2)</script>Hello",
                        ),
                    ),
            ),
        )

        composeRule.onNodeWithText("click Hello").assertIsDisplayed()
        composeRule.onAllNodesWithText("javascript", substring = true).fetchSemanticsNodes().let {
            assertTrue("no javascript: link text may surface", it.isEmpty())
        }
        composeRule.onAllNodesWithText("script", substring = true).fetchSemanticsNodes().let {
            assertTrue("no script tag may surface", it.isEmpty())
        }
    }

    @Test
    fun `error state renders localized copy, never server prose`() {
        render(ChatUiState(error = ChatError.GENERIC, messages = listOf(ChatMessageUi("m1", "user", "hi"))))

        composeRule.onNodeWithText("Something went wrong — try again.").assertIsDisplayed()
    }

    @Test
    fun `a truncated answer shows the local notice`() {
        render(
            ChatUiState(
                messages =
                    listOf(
                        ChatMessageUi(
                            id = "m1",
                            role = "assistant",
                            text = "cut",
                            truncated = true,
                        ),
                    ),
            ),
        )

        composeRule.onNodeWithText("The answer was truncated.").assertIsDisplayed()
    }

    private fun assistantWith(task: ChatTaskWire) =
        ChatMessageUi(
            id = "m1",
            role = "assistant",
            text = "Review this.",
            tasks = listOf(task),
        )

    private fun readTask(): ChatTaskWire =
        json.decodeFromJsonElement(
            ChatTaskWire.serializer(),
            json.parseToJsonElement(
                """{"schema_version":1,"proposal_id":"p-ask","task_type":"ask_user","title":"Which period?","status":"proposed","proposed_payload":{"questions":[{"id":"q1","prompt":"Which period?","kind":"single_choice","options":[{"value":"7d","label":"Last 7 days"},{"value":"30d","label":"Last 30 days"}]}]}}""",
            ),
        )

    private fun writeTask(): ChatTaskWire =
        json.decodeFromJsonElement(
            ChatTaskWire.serializer(),
            json.parseToJsonElement(
                """{"schema_version":1,"proposal_id":"p-write","task_type":"create_medication","title":"Add atorvastatin","status":"proposed","proposed_payload":{}}""",
            ),
        )
}
