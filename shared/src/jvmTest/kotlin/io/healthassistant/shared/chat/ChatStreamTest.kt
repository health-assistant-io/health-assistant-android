package io.healthassistant.shared.chat

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatStreamTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun recordedStream(): List<String> =
        listOf(
            "",
            ": keep-alive",
            """data: {"event":"session","session_id":"s-1"}""",
            """data: {"event":"flow_started","flow":"chat"}""",
            """data: {"event":"delta","text":"Your "}""",
            """data: {"event":"delta","text":"LDL is "}""",
            """data: {"event":"delta","text":"3.9 mmol/L."}""",
            """data: {"event":"citation","source":"get_biomarkers"}""",
            """data: {"event":"tool_call","id":"t1","name":"get_biomarkers","status":"done"}""",
            """data: {"event":"task","task":{"schema_version":1,"proposal_id":"p-ask","task_type":"ask_user","title":"Which period?","status":"proposed","proposed_payload":{"questions":[{"id":"q1","prompt":"Which period?","kind":"single_choice","required":true,"options":[{"value":"7d","label":"Last 7 days"},{"value":"30d","label":"Last 30 days"}]}]}}}""",
            """data: {"event":"task","task":{"schema_version":1,"proposal_id":"p-write","task_type":"create_medication","title":"Add atorvastatin","status":"proposed","proposed_payload":{"title":"Add atorvastatin"}}}""",
            """data: {"event":"interrupt"}""",
            """data: {"event":"flow_finished"}""",
        )

    @Test
    fun `recorded stream folds tokens citations and both card kinds`() {
        val acc = ChatTurnAccumulator()
        recordedStream().forEach { line -> ChatStream.parseLine(line)?.let(acc::apply) }

        val state = acc.state
        assertEquals("s-1", state.sessionId)
        assertEquals("Your LDL is 3.9 mmol/L.", state.text)
        assertEquals(listOf("get_biomarkers"), state.citations.map { it.source })
        assertEquals(listOf("p-ask", "p-write"), state.tasks.map { it.proposalId })
        assertTrue(state.tasks[0].isReadOnly)
        assertFalse("a write card must never be read-only", state.tasks[1].isReadOnly)
        assertTrue(state.interrupted)
        assertTrue(state.finished)
    }

    @Test
    fun `read-only ask_user card exposes its questions`() {
        val task = readTask()
        val questions = AskUserCard.questions(task.proposedPayload)

        assertEquals(1, questions.size)
        assertEquals("q1", questions[0].id)
        assertEquals(listOf("7d", "30d"), questions[0].options.map { it.value })
    }

    @Test
    fun `ask_user answers payload matches the resolve contract`() {
        val payload = AskUserCard.answersPayload(mapOf("q1" to AskUserCard.choiceAnswer("7d")))

        assertEquals("7d", payload["answers"]?.jsonObject?.get("q1")?.jsonPrimitive?.content)
    }

    @Test
    fun `flow failed frame carries a localized-safe code and retry flag`() {
        val event =
            ChatStream.parseLine(
                """data: {"event":"flow_failed","retryable":true,"code":"rate_limit","message":""}""",
            ) as ChatStreamEvent.FlowFailed

        assertEquals("rate_limit", event.code)
        assertTrue(event.retryable)
    }

    @Test
    fun `unknown and malformed frames are dropped`() {
        assertNull(ChatStream.parseLine(""))
        assertNull(ChatStream.parseLine(": keep-alive"))
        assertNull(ChatStream.parseLine("event: delta"))
        assertNull(ChatStream.parseLine("data: not json"))
        assertNull(ChatStream.parseLine("""data: {"event":"something_new"}"""))
        assertNull(ChatStream.parseLine("""data: {"event":{"nested":true}}"""))
        assertNull(ChatStream.parseLine("""data: {"event":"delta","text":{"nested":true}}"""))
    }

    @Test
    fun `malformed ask_user questions are dropped without throwing`() {
        val payload =
            json.parseToJsonElement(
                """{"questions":[{"id":{"bad":true},"prompt":"x"},{"id":"ok","prompt":"Fine","kind":"freetext"}]}""",
            ).jsonObject

        val questions = AskUserCard.questions(payload)

        assertEquals(listOf("ok"), questions.map { it.id })
    }

    @Test
    fun `sanitizer makes html and javascript links inert`() {
        val raw =
            "<script>alert(1)</script>Hello [click](javascript:alert(2)) " +
                "<a href=\"intent://evil\">link</a> [site](https://example.org/x)"
        val safe = ChatText.sanitize(raw)

        assertFalse(safe.contains("script", ignoreCase = true))
        assertFalse(safe.contains("javascript", ignoreCase = true))
        assertFalse(safe.contains("intent:", ignoreCase = true))
        assertEquals("Hello click link site (https://example.org/x)", safe)
    }

    @Test
    fun `sanitizer neutralises bare unsafe schemes and drops non-https links`() {
        val safe = ChatText.sanitize("javascript:alert(1) data:text/html [plain](http://example.org)")

        assertFalse(safe.contains("javascript:", ignoreCase = true))
        assertFalse(safe.contains("data:", ignoreCase = true))
        assertTrue("only https destinations survive as text", !safe.contains("http://example.org"))
        assertTrue(safe.contains("plain"))
    }

    @Test
    fun `text is hard capped and the stream reports truncation`() {
        val acc = ChatTurnAccumulator()
        repeat(100_000) { acc.apply(ChatStreamEvent.Delta("x")) }

        assertEquals(CHAT_TEXT_MAX_CHARS, acc.state.text.length)
        assertTrue(acc.state.truncated)
    }

    @Test
    fun `incremental sanitizer caps a hostile 100k stream per chunk`() {
        val stream = ChatTextStream()
        repeat(100_000) { stream.append("<a") }

        assertTrue(stream.truncated)
        assertEquals(CHAT_TEXT_MAX_CHARS, stream.snapshot().length)
    }

    @Test
    fun `resolver is default deny`() {
        assertEquals(false, task(resolver = "some_new_resolver", taskType = "ask_user").isReadOnly)
        assertEquals(true, task(resolver = "record_only", taskType = "mystery_card").isReadOnly)
        assertEquals(true, task(resolver = null, taskType = "ask_user").isReadOnly)
        assertEquals(false, task(resolver = null, taskType = "create_medication").isReadOnly)
    }

    @Test
    fun `render gate stays closed for a flood of unchanged frames`() {
        val gate = ChatRenderGate()
        val turn = ChatTurnState()
        var renders = 0
        repeat(10_000) {
            if (gate.shouldRender(turn, textRevision = 1, truncated = false)) renders++
        }

        assertEquals("only the first unchanged frame may render", 1, renders)
    }

    @Test
    fun `oversized sse lines are dropped before parsing`() {
        val oversized = """data: {"event":"delta","text":"${"x".repeat(MAX_SSE_LINE_CHARS)}"}"""
        assertNull(ChatStream.parseLine(oversized))
        assertEquals(
            "a line at the limit still parses",
            "ok",
            (ChatStream.parseLine("""data: {"event":"delta","text":"ok"}""") as ChatStreamEvent.Delta).text,
        )
    }

    @Test
    fun `citation targets are an allowlist`() {
        assertEquals(ChatCitationTarget.MEDICATIONS, citationTarget("get_medications"))
        assertEquals(ChatCitationTarget.BIOMARKERS, citationTarget("search_biomarkers"))
        assertEquals(ChatCitationTarget.RECORDS, citationTarget("get_examination"))
        assertEquals(ChatCitationTarget.INBOX, citationTarget("get_notifications"))
        assertNull("an unknown tool never becomes a navigation target", citationTarget("run_shell"))
    }

    private fun readTask(): ChatTaskWire {
        val frame =
            json.parseToJsonElement(
                """{"proposal_id":"p-ask","task_type":"ask_user","title":"Which period?","status":"proposed","proposed_payload":{"questions":[{"id":"q1","prompt":"Which period?","kind":"single_choice","required":true,"options":[{"value":"7d","label":"Last 7 days"},{"value":"30d","label":"Last 30 days"}]}]}}""",
            )
        return json.decodeFromJsonElement(ChatTaskWire.serializer(), frame)
    }

    private fun task(
        resolver: String?,
        taskType: String,
    ): ChatTaskWire {
        val obj =
            kotlinx.serialization.json.buildJsonObject {
                put("proposal_id", "p")
                put("task_type", taskType)
                put("status", "proposed")
                resolver?.let { put("resolver", it) }
            }
        return json.decodeFromJsonElement(ChatTaskWire.serializer(), obj)
    }
}
