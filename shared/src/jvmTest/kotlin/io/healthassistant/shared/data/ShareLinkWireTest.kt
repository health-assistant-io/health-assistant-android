package io.healthassistant.shared.data

import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

class ShareLinkWireTest {
    @Test
    fun `create request carries the anchor and locale`() {
        val body = shareCreateRequest(7, SharePasscodeLength.SIX, "2026-11-12", "el")

        assertEquals("7", body["expiry_days"]?.jsonPrimitive?.content)
        assertEquals("6", body["passcode_length"]?.jsonPrimitive?.content)
        assertEquals("2026-11-12", body["since"]?.jsonPrimitive?.content)
        assertEquals("el", body["locale"]?.jsonPrimitive?.content)
    }
}
