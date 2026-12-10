package io.healthassistant.shared.chat

import io.healthassistant.bridge.BridgeClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BridgeChatGatewayTest {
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

            val rows = BridgeChatGateway(client).listMessages("s-1")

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
                sessionId = "s-1",
                proposalId = "p-1",
                status = "confirmed",
                finalPayload = AskUserCard.answersPayload(mapOf("q1" to AskUserCard.choiceAnswer("7d"))),
            )

            val (method, path) = requests.single()
            assertEquals("POST", method)
            assertTrue(path.endsWith("/ai/sessions/s-1/tasks/p-1/resolve"))
        }
}
