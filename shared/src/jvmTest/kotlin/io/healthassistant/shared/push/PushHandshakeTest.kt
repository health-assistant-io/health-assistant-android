package io.healthassistant.shared.push

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PushHandshakeTest {
    @Test
    fun `endpoint challenge is recognised and extracted`() {
        assertEquals(
            "challenge-123",
            PushHandshake.challengeOf(
                """{"type":"endpoint_challenge","challenge":"challenge-123"}""",
            ),
        )
    }

    @Test
    fun `a normal notification is not a challenge`() {
        assertNull(PushHandshake.challengeOf("""{"type":"medication","title":"Take it","body":"Now"}"""))
        assertNull(PushHandshake.challengeOf("""{"type":"endpoint_challenge"}"""))
        assertNull(PushHandshake.challengeOf("not json"))
    }

    @Test
    fun `new registration reply exposes the pending challenge`() {
        assertEquals(
            "abc",
            PushHandshake.pendingChallengeId("""{"pending":true,"challenge_id":"abc"}"""),
        )
    }

    @Test
    fun `old registration reply is treated as already registered`() {
        assertNull(
            PushHandshake.pendingChallengeId(
                """{"id":"123","user_id":"u","device_id":"d","platform":"unifiedpush"}""",
            ),
        )
    }

    @Test
    fun `registration body carries the device fields`() {
        val body =
            PushHandshake
                .registrationBody("device-1", "unifiedpush", "https://push.example/abc", "1.3.0")
                .decodeToString()
        assertTrue(body.contains(""""device_id":"device-1""""))
        assertTrue(body.contains(""""platform":"unifiedpush""""))
        assertTrue(body.contains(""""endpoint_url":"https://push.example/abc""""))
        assertTrue(body.contains(""""app_version":"1.3.0""""))
    }

    @Test
    fun `confirm body carries only the challenge`() {
        assertEquals(
            """{"challenge_id":"abc"}""",
            PushHandshake.confirmBody("abc").decodeToString(),
        )
    }
}
