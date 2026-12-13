package io.healthassistant.android.data

import io.healthassistant.bridge.BridgeException
import io.healthassistant.shared.onboarding.ConnectFailureReason
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

class ConnectFailureMapperTest {
    private val https = "https://ha.example.com"
    private val http = "http://10.0.2.2:8000"

    @Test
    fun `http base url is cleartext even with no exception`() {
        assertEquals(ConnectFailureReason.CleartextHttp, ConnectFailureMapper.classify(http))
    }

    @Test
    fun `wrapped tls failure is classified through the cause chain`() {
        val wrapped = IOException("handshake failed", SSLHandshakeException("trust anchor not found"))
        assertEquals(ConnectFailureReason.TlsNotTrusted, ConnectFailureMapper.classify(https, wrapped))
    }

    @Test
    fun `connect and timeout errors are unreachable`() {
        assertEquals(ConnectFailureReason.Unreachable, ConnectFailureMapper.classify(https, ConnectException("refused")))
        assertEquals(ConnectFailureReason.Unreachable, ConnectFailureMapper.classify(https, SocketTimeoutException("timeout")))
        assertEquals(ConnectFailureReason.Unreachable, ConnectFailureMapper.classify(https, UnknownHostException("no dns")))
    }

    @Test
    fun `http status carried by a bridge exception is a rejected secret`() {
        val rejected = BridgeException(401, """{"detail":"Invalid or missing X-Api-Signature."}""")
        assertEquals(ConnectFailureReason.SecretRejected, ConnectFailureMapper.classify(https, IOException("wrapped", rejected)))
    }

    @Test
    fun `an unknown failure stays unknown`() {
        assertEquals(ConnectFailureReason.Unknown, ConnectFailureMapper.classify(https, IllegalStateException("boom")))
        assertEquals(ConnectFailureReason.Unknown, ConnectFailureMapper.classify(https))
    }
}
