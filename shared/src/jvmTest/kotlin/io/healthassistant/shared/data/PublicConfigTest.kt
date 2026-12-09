package io.healthassistant.shared.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PublicConfigTest {
    @Test
    fun `reachable frontend origin is used as-is`() {
        val resolved =
            PublicConfig.resolveFrontendOrigin(
                frontendBaseUrl = "http://10.0.0.5:3000",
                clientBaseUrl = "http://10.0.0.5:8000",
                connectionBaseUrl = "http://10.0.0.5:8000",
            )

        assertEquals("http://10.0.0.5:3000", resolved)
    }

    @Test
    fun `loopback frontend origin is rewritten to the connection host keeping its port`() {
        val resolved =
            PublicConfig.resolveFrontendOrigin(
                frontendBaseUrl = "http://localhost:3000",
                clientBaseUrl = "http://10.0.0.5:8000",
                connectionBaseUrl = "http://10.0.0.5:8000",
            )

        assertEquals("http://10.0.0.5:3000", resolved)
    }

    @Test
    fun `frontend falls back to client connect url when absent`() {
        val resolved =
            PublicConfig.resolveFrontendOrigin(
                frontendBaseUrl = null,
                clientBaseUrl = "http://10.0.0.5:8000",
                connectionBaseUrl = "http://10.0.0.5:8000",
            )

        assertEquals("http://10.0.0.5:8000", resolved)
    }

    @Test
    fun `null advertised origins resolve to null`() {
        assertNull(
            PublicConfig.resolveFrontendOrigin(
                frontendBaseUrl = null,
                clientBaseUrl = null,
                connectionBaseUrl = "http://10.0.0.5:8000",
            ),
        )
        assertNull(
            PublicConfig.resolveFrontendOrigin(
                frontendBaseUrl = "  ",
                clientBaseUrl = "  ",
                connectionBaseUrl = "http://10.0.0.5:8000",
            ),
        )
    }

    @Test
    fun `default ports are omitted when rewriting a loopback origin`() {
        assertEquals(
            "https://10.0.0.5",
            PublicConfig.resolveFrontendOrigin(
                frontendBaseUrl = "https://localhost:443",
                clientBaseUrl = null,
                connectionBaseUrl = "https://10.0.0.5:8443",
            ),
        )
    }

    @Test
    fun `ipv6 loopback is detected and rewritten with brackets`() {
        assertTrue(PublicConfig.isLoopback("http://[::1]:3000"))
        assertEquals(
            "http://[fd00::5]:3000",
            PublicConfig.resolveFrontendOrigin(
                frontendBaseUrl = "http://[::1]:3000",
                clientBaseUrl = null,
                connectionBaseUrl = "http://[fd00::5]:8000",
            ),
        )
    }

    @Test
    fun `url parsing rejects malformed values and keeps explicit ports`() {
        assertNull(parseUrl("not-a-url"))
        assertNull(parseUrl("ftp://10.0.0.5:21"))
        assertNull(parseUrl("http://10.0.0.5:not-a-port"))
        val parsed = parseUrl("http://user@10.0.0.5:8000/path")
        assertEquals("10.0.0.5", parsed?.host)
        assertEquals(8000, parsed?.port)
    }
}
