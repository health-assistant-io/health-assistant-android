package io.healthassistant.android.chat

import io.healthassistant.shared.chat.CHAT_TEXT_MAX_CHARS
import io.healthassistant.shared.chat.ChatGateway
import io.healthassistant.shared.chat.ChatMessageWire
import io.healthassistant.shared.chat.ChatSessionWire
import io.healthassistant.shared.data.repository.ConnectivityProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private val recordedStream =
        listOf(
            """data: {"event":"session","session_id":"s-1"}""",
            """data: {"event":"delta","text":"Your LDL is "}""",
            """data: {"event":"delta","text":"3.9 mmol/L."}""",
            """data: {"event":"citation","source":"get_biomarkers"}""",
            READ_TASK_FRAME,
            WRITE_TASK_FRAME,
            """data: {"event":"interrupt"}""",
            """data: {"event":"flow_finished"}""",
        )

    @Test
    fun `recorded stream renders tokens citations and both card kinds`() =
        runTest(dispatcher) {
            val gateway = FakeChatGateway(streamLines = recordedStream)
            val vm = ChatViewModel(gateway, ConnectivityProvider { true }, dispatcher)
            advanceUntilIdle()

            vm.updateDraft("What is my LDL?")
            vm.send()
            advanceUntilIdle()

            val state = vm.state.value
            assertEquals("s-1", state.activeSessionId)
            assertFalse(state.streaming)
            assertEquals(listOf("user", "assistant"), state.messages.map { it.role })
            val assistant = state.messages.last()
            assertEquals("Your LDL is 3.9 mmol/L.", assistant.text)
            assertEquals(listOf("get_biomarkers"), assistant.citations.map { it.source })
            assertEquals(listOf("p-ask", "p-write"), assistant.tasks.map { it.proposalId })
            assertTrue(assistant.tasks[0].isReadOnly)
            assertFalse(assistant.tasks[1].isReadOnly)
        }

    @Test
    fun `cancelling a turn keeps the partial answer and stops streaming`() =
        runTest(dispatcher) {
            val gateway =
                FakeChatGateway(
                    streamFlow = {
                        flow {
                            emit("""data: {"event":"session","session_id":"s-1"}""")
                            emit("""data: {"event":"delta","text":"Partial"}""")
                            awaitCancellation()
                        }
                    },
                )
            val vm = ChatViewModel(gateway, ConnectivityProvider { true }, dispatcher)
            advanceUntilIdle()
            vm.updateDraft("go")
            vm.send()
            runCurrent()

            vm.cancelTurn()
            advanceUntilIdle()

            val assistant =
                vm.state.value.messages
                    .last()
            assertFalse(vm.state.value.streaming)
            assertEquals("Partial", assistant.text)
            assertEquals(1, gateway.streamCalls)
        }

    @Test
    fun `offline send sets the offline state and never calls the bridge`() =
        runTest(dispatcher) {
            val gateway = FakeChatGateway(streamLines = recordedStream)
            val vm = ChatViewModel(gateway, ConnectivityProvider { false }, dispatcher)
            advanceUntilIdle()

            vm.updateDraft("hello")
            vm.send()
            advanceUntilIdle()

            assertTrue(vm.state.value.offline)
            assertEquals(0, gateway.streamCalls)
            assertTrue(
                vm.state.value.messages
                    .isEmpty(),
            )
        }

    @Test
    fun `a write card never issues a resolving request`() =
        runTest(dispatcher) {
            val gateway = FakeChatGateway(streamLines = recordedStream)
            val vm = ChatViewModel(gateway, ConnectivityProvider { true }, dispatcher)
            advanceUntilIdle()
            vm.updateDraft("add a medication")
            vm.send()
            advanceUntilIdle()

            val writeCard =
                vm.state.value.messages
                    .last()
                    .tasks
                    .first { it.proposalId == "p-write" }
            vm.resolveReadOnly(writeCard, emptyMap())
            advanceUntilIdle()

            assertTrue("a write card is a preview only", gateway.resolveCalls.isEmpty())
        }

    @Test
    fun `a read-only card resolves and continues the turn`() =
        runTest(dispatcher) {
            val gateway = FakeChatGateway(streamLines = recordedStream)
            val vm = ChatViewModel(gateway, ConnectivityProvider { true }, dispatcher)
            advanceUntilIdle()
            vm.updateDraft("which period?")
            vm.send()
            advanceUntilIdle()

            val readCard =
                vm.state.value.messages
                    .last()
                    .tasks
                    .first { it.proposalId == "p-ask" }
            vm.resolveReadOnly(
                readCard,
                mapOf(
                    "q1" to
                        io.healthassistant.shared.chat.AskUserCard
                            .choiceAnswer("7d"),
                ),
            )
            advanceUntilIdle()

            assertEquals(1, gateway.resolveCalls.size)
            val call = gateway.resolveCalls.single()
            assertEquals("s-1", call.sessionId)
            assertEquals("p-ask", call.proposalId)
            assertEquals("confirmed", call.status)
            assertEquals(
                "7d",
                (call.finalPayload?.get("answers") as JsonObject)["q1"]?.jsonPrimitive?.content,
            )
            assertEquals(1, gateway.resumeCalls)
            assertEquals(
                "confirmed",
                vm.state.value.messages
                    .flatMap { it.tasks }
                    .first { it.proposalId == "p-ask" }
                    .status,
            )
        }

    @Test
    fun `a malicious model payload is rendered inert`() =
        runTest(dispatcher) {
            val gateway =
                FakeChatGateway(
                    streamLines =
                        listOf(
                            """data: {"event":"session","session_id":"s-1"}""",
                            """data: {"event":"delta","text":"[click](javascript:alert(1)) <script>alert(2)</script>Hello"}""",
                            """data: {"event":"flow_finished"}""",
                        ),
                )
            val vm = ChatViewModel(gateway, ConnectivityProvider { true }, dispatcher)
            advanceUntilIdle()
            vm.updateDraft("hi")
            vm.send()
            advanceUntilIdle()

            val text =
                vm.state.value.messages
                    .last()
                    .text
            assertFalse(text.contains("javascript", ignoreCase = true))
            assertFalse(text.contains("script", ignoreCase = true))
            assertEquals("click Hello", text)
            assertNull(vm.state.value.error)
        }

    @Test
    fun `server failure is mapped to a local error and never keeps prose`() =
        runTest(dispatcher) {
            val gateway =
                FakeChatGateway(
                    streamLines =
                        listOf(
                            """data: {"event":"session","session_id":"s-1"}""",
                            """data: {"event":"delta","text":"partial"}""",
                            """data: {"event":"flow_failed","retryable":true,"code":"rate_limit","message":"Click http://evil.example now"}""",
                        ),
                )
            val vm = ChatViewModel(gateway, ConnectivityProvider { true }, dispatcher)
            advanceUntilIdle()
            vm.updateDraft("hi")
            vm.send()
            advanceUntilIdle()

            assertEquals(ChatError.RATE_LIMIT, vm.state.value.error)
            assertEquals(
                "partial",
                vm.state.value.messages
                    .last()
                    .text,
            )
        }

    @Test
    fun `an oversized answer is hard capped and marked truncated`() =
        runTest(dispatcher) {
            val gateway =
                FakeChatGateway(
                    streamLines =
                        buildList {
                            add("""data: {"event":"session","session_id":"s-1"}""")
                            repeat(100) { add("""data: {"event":"delta","text":"${"x".repeat(1_000)}"}""") }
                            add("""data: {"event":"flow_finished"}""")
                        },
                )
            val vm = ChatViewModel(gateway, ConnectivityProvider { true }, dispatcher)
            advanceUntilIdle()
            vm.updateDraft("hi")
            vm.send()
            advanceUntilIdle()

            val assistant =
                vm.state.value.messages
                    .last()
            assertEquals(CHAT_TEXT_MAX_CHARS, assistant.text.length)
            assertTrue(assistant.truncated)
        }

    @Test
    fun `a flood of non-delta frames publishes a bounded number of snapshots`() =
        runTest(dispatcher) {
            val frames =
                buildList {
                    add("""data: {"event":"session","session_id":"s-1"}""")
                    add("""data: {"event":"delta","text":"${"x".repeat(CHAT_TEXT_MAX_CHARS)}"}""")
                    repeat(10_000) { add("""data: {"event":"node_started","node":"n"}""") }
                    add("""data: {"event":"flow_finished"}""")
                }
            val vm = ChatViewModel(FakeChatGateway(streamLines = frames), ConnectivityProvider { true }, dispatcher)
            advanceUntilIdle()
            vm.updateDraft("hi")
            vm.send()
            advanceUntilIdle()

            assertTrue("snapshots=${vm.renderedSnapshots}", vm.renderedSnapshots < 50)
            assertEquals(
                CHAT_TEXT_MAX_CHARS,
                vm.state.value.messages
                    .last()
                    .text.length,
            )
        }

    private class FakeChatGateway(
        private val streamLines: List<String> = emptyList(),
        private val streamFlow: (() -> Flow<String>)? = null,
    ) : ChatGateway {
        var streamCalls = 0
        var resumeCalls = 0
        val resolveCalls = mutableListOf<ResolveCall>()

        data class ResolveCall(
            val sessionId: String,
            val proposalId: String,
            val status: String,
            val finalPayload: JsonObject?,
        )

        override suspend fun listSessions(): List<ChatSessionWire> = emptyList()

        override suspend fun listMessages(sessionId: String): List<ChatMessageWire> = emptyList()

        override suspend fun renameSession(
            sessionId: String,
            title: String,
        ): ChatSessionWire = ChatSessionWire(id = sessionId, title = title)

        override suspend fun resolveTask(
            sessionId: String,
            proposalId: String,
            status: String,
            finalPayload: JsonObject?,
        ) {
            resolveCalls += ResolveCall(sessionId, proposalId, status, finalPayload)
        }

        override suspend fun transcribe(
            audio: ByteArray,
            mime: String,
        ): String = "transcribed"

        override fun streamChat(
            message: String,
            sessionId: String?,
        ): Flow<String> {
            streamCalls++
            return streamFlow?.invoke() ?: flow { streamLines.forEach { emit(it) } }
        }

        override fun resume(
            sessionId: String,
            messageId: String?,
        ): Flow<String> {
            resumeCalls++
            return flow { emit("""data: {"event":"flow_finished"}""") }
        }
    }

    companion object {
        private const val READ_TASK_FRAME =
            """data: {"event":"task","task":{"schema_version":1,"proposal_id":"p-ask","task_type":"ask_user","title":"Which period?","status":"proposed","proposed_payload":{"questions":[{"id":"q1","prompt":"Which period?","kind":"single_choice","options":[{"value":"7d","label":"Last 7 days"}]}]}}}"""

        private const val WRITE_TASK_FRAME =
            """data: {"event":"task","task":{"schema_version":1,"proposal_id":"p-write","task_type":"create_medication","title":"Add atorvastatin","status":"proposed","proposed_payload":{"title":"Add atorvastatin"}}}"""
    }
}
