package io.healthassistant.shared.chat

import io.healthassistant.bridge.BridgeClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BridgeChatGatewayTest {
    private val sessionId = "11111111-1111-4111-8111-111111111111"
    private val proposalId = "22222222-2222-4222-8222-222222222222"

    @Test
    fun `transcribe posts audio to the bridge transcribe route`() =
        runBlocking {
            val paths = mutableListOf<String>()
            val client =
                BridgeClient(
                    baseUrl = "https://example.test",
                    integrationId = "00000000-0000-0000-0000-000000000000",
                    apiSecret = "test-secret-16chars!",
                    client =
                        HttpClient(
                            MockEngine { request ->
                                paths += request.url.encodedPath
                                respond("""{"text":"take my metformin","success":true}""", HttpStatusCode.OK)
                            },
                        ),
                )

            val text = BridgeChatGateway(client).transcribe(byteArrayOf(1, 2, 3), "audio/mp4")

            assertEquals("take my metformin", text)
            assertTrue(paths.single().endsWith("/ai/transcribe"))
        }

    @Test
    fun `list messages decodes the history envelope and returns oldest first`() =
        runBlocking {
            val client =
                BridgeClient(
                    baseUrl = "https://example.test",
                    integrationId = "00000000-0000-0000-0000-000000000000",
                    apiSecret = "test-secret-16chars!",
                    client =
                        HttpClient(
                            MockEngine {
                                respond(
                                    """{"data":[{"id":"m2","role":"assistant","content":{"text":"second"},"citations":[{"source":"get_medications","label":"Meds"}]},{"id":"m1","role":"user","content":{"text":"first"}}]}""",
                                    HttpStatusCode.OK,
                                )
                            },
                        ),
                )

            val rows = BridgeChatGateway(client).listMessages(sessionId)

            assertEquals(listOf("m1", "m2"), rows.map { it.id })
            assertEquals("second", rows[1].text)
            assertEquals("Meds", rows[1].citations.single().label)
        }

    @Test
    fun `resolve posts the read-only outcome to the per-task route`() =
        runBlocking {
            val requests = mutableListOf<Pair<String, String>>()
            val client =
                BridgeClient(
                    baseUrl = "https://example.test",
                    integrationId = "00000000-0000-0000-0000-000000000000",
                    apiSecret = "test-secret-16chars!",
                    client =
                        HttpClient(
                            MockEngine { request ->
                                requests += request.method.value to request.url.encodedPath
                                respond("""{"success":true}""", HttpStatusCode.OK)
                            },
                        ),
                )

            BridgeChatGateway(client).resolveTask(
                sessionId = sessionId,
                proposalId = proposalId,
                status = "confirmed",
                finalPayload = AskUserCard.answersPayload(mapOf("q1" to AskUserCard.choiceAnswer("7d"))),
            )

            val (method, path) = requests.single()
            assertEquals("POST", method)
            assertTrue(path.endsWith("/ai/sessions/$sessionId/tasks/$proposalId/resolve"))
        }

    @Test
    fun `oversized stream line is dropped and the stream survives`() =
        runBlocking {
            val huge = "data: " + "x".repeat(MAX_SSE_LINE_CHARS + 1)
            val body = huge + "\n\ndata: {\"event\":\"delta\",\"text\":\"ok\"}\n\n"
            val client =
                BridgeClient(
                    baseUrl = "https://example.test",
                    integrationId = "00000000-0000-0000-0000-000000000000",
                    apiSecret = "test-secret-16chars!",
                    client = HttpClient(MockEngine { respond("{}", HttpStatusCode.OK) }),
                    streamClient = HttpClient(MockEngine { respond(body, HttpStatusCode.OK) }),
                )
            val gateway = BridgeChatGateway(client)

            val lines = gateway.streamChat("hi", null).toList()

            val dataLines = lines.filter { it.isNotBlank() }
            assertEquals(1, dataLines.size)
            assertTrue(dataLines.single().contains("\"delta\""))
            assertEquals(1L, gateway.droppedStreamLines)
        }

    @Test
    fun `rejects a non-uuid id before any signed request`() =
        runBlocking {
            var calls = 0
            val client =
                BridgeClient(
                    baseUrl = "https://example.test",
                    integrationId = "00000000-0000-0000-0000-000000000000",
                    apiSecret = "test-secret-16chars!",
                    client =
                        HttpClient(
                            MockEngine {
                                calls++
                                respond("{}", HttpStatusCode.OK)
                            },
                        ),
                )
            val gateway = BridgeChatGateway(client)

            val failures =
                listOf(
                    runCatching { gateway.listMessages("s-1") },
                    runCatching { gateway.renameSession("../escape", "x") },
                    runCatching { gateway.resolveTask("s-1", proposalId, "confirmed") },
                    runCatching { gateway.resume("../escape") },
                    runCatching { gateway.streamChat("hi", "s-1") },
                )

            assertTrue(failures.all { it.exceptionOrNull() is IllegalArgumentException })
            assertEquals("no request may be signed for an invalid id", 0, calls)
        }
}
