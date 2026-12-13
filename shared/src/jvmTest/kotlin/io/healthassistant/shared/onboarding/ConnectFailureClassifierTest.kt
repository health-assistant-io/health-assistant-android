package io.healthassistant.shared.onboarding

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectFailureClassifierTest {
    @Test
    fun `http scheme is a cleartext refusal without an opt-in`() {
        assertEquals(ConnectFailureReason.CleartextHttp, ConnectFailureClassifier.classify("http"))
        assertEquals(ConnectFailureReason.CleartextHttp, ConnectFailureClassifier.classify("HTTP"))
    }

    @Test
    fun `permitted cleartext reports the transport outcome, not a refusal`() {
        assertEquals(
            ConnectFailureReason.Unreachable,
            ConnectFailureClassifier.classify("http", "java.net.ConnectException", cleartextPermitted = true),
        )
        assertEquals(
            ConnectFailureReason.SecretRejected,
            ConnectFailureClassifier.classify("http", httpStatus = 401, cleartextPermitted = true),
        )
        assertEquals(
            ConnectFailureReason.Unknown,
            ConnectFailureClassifier.classify("http", cleartextPermitted = true),
        )
    }

    @Test
    fun `scheme is parsed from the base url`() {
        assertEquals("https", ConnectFailureClassifier.schemeOf("https://ha.example.com"))
        assertEquals("http", ConnectFailureClassifier.schemeOf("http://10.0.2.2:8000"))
        assertNull(ConnectFailureClassifier.schemeOf("ha.example.com"))
        assertTrue(ConnectFailureClassifier.isCleartext("http://10.0.2.2:8000"))
        assertFalse(ConnectFailureClassifier.isCleartext("https://ha.example.com"))
    }

    @Test
    fun `unknown ca and hostname mismatch are tls failures`() {
        assertEquals(
            ConnectFailureReason.TlsNotTrusted,
            ConnectFailureClassifier.classify("https", "javax.net.ssl.SSLHandshakeException"),
        )
        assertEquals(
            ConnectFailureReason.TlsNotTrusted,
            ConnectFailureClassifier.classify("https", "SSLPeerUnverifiedException"),
        )
        assertEquals(
            ConnectFailureReason.TlsNotTrusted,
            ConnectFailureClassifier.classify("https", "java.security.cert.CertPathValidatorException"),
        )
    }

    @Test
    fun `connect and timeout failures are unreachable`() {
        assertEquals(ConnectFailureReason.Unreachable, ConnectFailureClassifier.classify("https", "java.net.ConnectException"))
        assertEquals(ConnectFailureReason.Unreachable, ConnectFailureClassifier.classify("https", "SocketTimeoutException"))
        assertEquals(ConnectFailureReason.Unreachable, ConnectFailureClassifier.classify("https", "UnknownHostException"))
        assertEquals(
            ConnectFailureReason.Unreachable,
            ConnectFailureClassifier.classify("https", "io.ktor.client.network.sockets.ConnectTimeoutException"),
        )
        assertEquals(
            ConnectFailureReason.Unreachable,
            ConnectFailureClassifier.classify("https", "TimeoutCancellationException"),
        )
    }

    @Test
    fun `401 and 403 are a rejected secret`() {
        assertEquals(ConnectFailureReason.SecretRejected, ConnectFailureClassifier.classify("https", httpStatus = 401))
        assertEquals(ConnectFailureReason.SecretRejected, ConnectFailureClassifier.classify("https", httpStatus = 403))
    }

    @Test
    fun `5xx and 429 are a server error`() {
        assertEquals(ConnectFailureReason.ServerError, ConnectFailureClassifier.classify("https", httpStatus = 429))
        assertEquals(ConnectFailureReason.ServerError, ConnectFailureClassifier.classify("https", httpStatus = 503))
    }

    @Test
    fun `platform cleartext block is reported as cleartext even over https`() {
        assertEquals(
            ConnectFailureReason.CleartextHttp,
            ConnectFailureClassifier.classify("https", "java.net.UnknownServiceException"),
        )
    }

    @Test
    fun `an unknown failure stays unknown`() {
        assertEquals(ConnectFailureReason.Unknown, ConnectFailureClassifier.classify("https"))
        assertEquals(ConnectFailureReason.Unknown, ConnectFailureClassifier.classify("https", "IllegalStateException"))
    }
}
