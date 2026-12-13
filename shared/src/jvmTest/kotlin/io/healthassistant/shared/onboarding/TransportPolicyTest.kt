package io.healthassistant.shared.onboarding

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TransportPolicyTest {
    @Test
    fun `loopback hosts`() {
        assertEquals(HostClass.Loopback, TransportPolicy.classifyHost("localhost"))
        assertEquals(HostClass.Loopback, TransportPolicy.classifyHost("LOCALHOST"))
        assertEquals(HostClass.Loopback, TransportPolicy.classifyHost("api.localhost"))
        assertEquals(HostClass.Loopback, TransportPolicy.classifyHost("127.0.0.1"))
        assertEquals(HostClass.Loopback, TransportPolicy.classifyHost("127.42.0.9"))
        assertEquals(HostClass.Loopback, TransportPolicy.classifyHost("::1"))
        assertEquals(HostClass.Loopback, TransportPolicy.classifyHost("0:0:0:0:0:0:0:1"))
    }

    @Test
    fun `rfc1918 hosts are private`() {
        assertEquals(HostClass.Private, TransportPolicy.classifyHost("10.0.0.1"))
        assertEquals(HostClass.Private, TransportPolicy.classifyHost("172.16.0.1"))
        assertEquals(HostClass.Private, TransportPolicy.classifyHost("172.31.255.254"))
        assertEquals(HostClass.Private, TransportPolicy.classifyHost("192.168.1.10"))
    }

    @Test
    fun `hosts just outside the private ranges stay public`() {
        assertEquals(HostClass.Public, TransportPolicy.classifyHost("172.15.0.1"))
        assertEquals(HostClass.Public, TransportPolicy.classifyHost("172.32.0.1"))
        assertEquals(HostClass.Public, TransportPolicy.classifyHost("192.167.1.1"))
    }

    @Test
    fun `link-local hosts`() {
        assertEquals(HostClass.LinkLocal, TransportPolicy.classifyHost("169.254.10.20"))
        assertEquals(HostClass.LinkLocal, TransportPolicy.classifyHost("fe80::1"))
        assertEquals(HostClass.LinkLocal, TransportPolicy.classifyHost("febf::1"))
    }

    @Test
    fun `local names`() {
        assertEquals(HostClass.LocalName, TransportPolicy.classifyHost("ha.local"))
        assertEquals(HostClass.LocalName, TransportPolicy.classifyHost("medbox.local."))
        assertEquals(HostClass.LocalName, TransportPolicy.classifyHost("myserver"))
    }

    @Test
    fun `public hosts`() {
        assertEquals(HostClass.Public, TransportPolicy.classifyHost("8.8.8.8"))
        assertEquals(HostClass.Public, TransportPolicy.classifyHost("ha.example.com"))
        assertEquals(HostClass.Public, TransportPolicy.classifyHost("2001:db8::1"))
        assertEquals(HostClass.Public, TransportPolicy.classifyHost("fd00::1"))
    }

    @Test
    fun `invalid hosts fail closed`() {
        assertEquals(HostClass.Invalid, TransportPolicy.classifyHost(""))
        assertEquals(HostClass.Invalid, TransportPolicy.classifyHost("999.1.1.1"))
        assertEquals(HostClass.Invalid, TransportPolicy.classifyHost("10.0.0"))
        assertEquals(HostClass.Invalid, TransportPolicy.classifyHost("bad host"))
        assertEquals(HostClass.Invalid, TransportPolicy.classifyHost("foo_bar.example"))
        assertEquals(HostClass.Invalid, TransportPolicy.classifyHost("::gggg"))
    }

    @Test
    fun `https is always allowed`() {
        assertEquals(CleartextDecision.Allowed, TransportPolicy.decision("https://ha.example.com", false))
        assertEquals(CleartextDecision.Allowed, TransportPolicy.decision("https://192.168.1.10:8000", false))
        assertEquals(CleartextDecision.Allowed, TransportPolicy.decision("https://localhost:8000", false))
    }

    @Test
    fun `public http is refused even with the opt-in`() {
        assertEquals(CleartextDecision.RefusedPublic, TransportPolicy.decision("http://ha.example.com", false))
        assertEquals(CleartextDecision.RefusedPublic, TransportPolicy.decision("http://ha.example.com", true))
        assertEquals(CleartextDecision.RefusedPublic, TransportPolicy.decision("http://8.8.8.8", true))
        assertEquals(CleartextDecision.RefusedPublic, TransportPolicy.decision("http://[2001:db8::1]", true))
    }

    @Test
    fun `private http needs consent and is allowed after it`() {
        assertEquals(CleartextDecision.NeedsConsent, TransportPolicy.decision("http://192.168.1.10:8000", false))
        assertEquals(CleartextDecision.Allowed, TransportPolicy.decision("http://192.168.1.10:8000", true))
        assertEquals(CleartextDecision.NeedsConsent, TransportPolicy.decision("http://10.0.0.5", false))
        assertEquals(CleartextDecision.NeedsConsent, TransportPolicy.decision("http://172.16.4.5", false))
    }

    @Test
    fun `link-local and local-name http need consent`() {
        assertEquals(CleartextDecision.NeedsConsent, TransportPolicy.decision("http://169.254.3.4:8000", false))
        assertEquals(CleartextDecision.NeedsConsent, TransportPolicy.decision("http://[fe80::1]", false))
        assertEquals(CleartextDecision.NeedsConsent, TransportPolicy.decision("http://medbox.local:8000", false))
        assertEquals(CleartextDecision.NeedsConsent, TransportPolicy.decision("http://myserver:8000", false))
    }

    @Test
    fun `loopback http needs consent and is allowed after it`() {
        assertEquals(CleartextDecision.NeedsConsent, TransportPolicy.decision("http://127.0.0.1:8000", false))
        assertEquals(CleartextDecision.NeedsConsent, TransportPolicy.decision("http://localhost", false))
        assertEquals(CleartextDecision.NeedsConsent, TransportPolicy.decision("http://[::1]:8000", false))
        assertEquals(CleartextDecision.Allowed, TransportPolicy.decision("http://127.0.0.1:8000", true))
    }

    @Test
    fun `malformed urls and invalid http hosts fail closed`() {
        assertEquals(CleartextDecision.RefusedPublic, TransportPolicy.decision("not a url", true))
        assertEquals(CleartextDecision.RefusedPublic, TransportPolicy.decision("ftp://ha.example.com", true))
        assertEquals(CleartextDecision.RefusedPublic, TransportPolicy.decision("http://999.1.1.1", true))
        assertFalse(TransportPolicy.isCleartext("https://ha.example.com"))
        assertTrue(TransportPolicy.isCleartext("http://ha.example.com"))
    }
}
