package io.healthassistant.android.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Gate for the pure URL join the web hand-off entry points rely on. */
class WebAppLauncherTest {
    @Test
    fun blank_or_null_origin_yields_null() {
        assertNull(webAppUrl(null))
        assertNull(webAppUrl(""))
        assertNull(webAppUrl("   "))
    }

    @Test
    fun non_http_origin_yields_null() {
        assertNull(webAppUrl("healthassistant://connect"))
        assertNull(webAppUrl("192.168.1.50:8000"))
    }

    @Test
    fun bare_origin_returns_trimmed_origin() {
        assertEquals("https://health.example", webAppUrl("https://health.example"))
        assertEquals("https://health.example", webAppUrl("https://health.example/"))
        assertEquals("http://10.0.0.2:8000", webAppUrl("http://10.0.0.2:8000/"))
    }

    @Test
    fun path_is_joined_with_single_slash() {
        assertEquals("https://health.example/ai-assistant", webAppUrl("https://health.example", "ai-assistant"))
        assertEquals("https://health.example/ai-assistant", webAppUrl("https://health.example/", "/ai-assistant"))
        assertEquals(
            "https://health.example/examinations/e1",
            webAppUrl("https://health.example//", "examinations/e1"),
        )
    }

    @Test
    fun blank_path_returns_origin_only() {
        assertEquals("https://health.example", webAppUrl("https://health.example", ""))
        assertEquals("https://health.example", webAppUrl("https://health.example/", "  "))
    }

    @Test
    fun `integrations url trusts only same-host https origins and falls back to the base url`() {
        assertEquals(
            "https://health.example/settings/integrations",
            integrationsWebUrl("https://health.example/", "https://health.example"),
        )
        assertEquals(
            "https://api.health.example/settings/integrations",
            integrationsWebUrl("https://evil.example/", "https://api.health.example"),
        )
        assertEquals(
            "https://api.health.example/settings/integrations",
            integrationsWebUrl("https://app.api.health.example", "https://api.health.example"),
        )
        assertEquals(
            "https://api.health.example/settings/integrations",
            integrationsWebUrl("https://user@api.health.example", "https://api.health.example"),
        )
        assertEquals(
            "https://api.health.example/settings/integrations",
            integrationsWebUrl("http://api.health.example", "https://api.health.example"),
        )
        assertNull(integrationsWebUrl(null, null))
        assertNull(integrationsWebUrl("healthassistant://connect", null))
    }

    @Test
    fun `cleartext advertisement is refused unless the connection explicitly allows cleartext`() {
        assertNull(integrationsWebUrl(null, "http://10.0.0.2:8000", allowCleartext = false))
        assertEquals(
            "http://10.0.0.2:8000/settings/integrations",
            integrationsWebUrl("http://10.0.0.2:8000", "http://10.0.0.2:8000", allowCleartext = true),
        )
        assertEquals(
            "http://10.0.0.2:8000/settings/integrations",
            integrationsWebUrl("http://10.0.0.2:3000", "http://10.0.0.2:8000", allowCleartext = true),
        )
        assertNull(
            integrationsWebUrl("http://public.example.com", "http://public.example.com", allowCleartext = true),
        )
    }

    @Test
    fun `odd ports userinfo and scheme mismatches are refused`() {
        assertNull(integrationsWebUrl(null, "https://user@api.example.com"))
        assertNull(integrationsWebUrl(null, "https://user:pass@api.example.com"))
        assertNull(integrationsWebUrl(null, "https://api.example.com:99999"))
        assertEquals(
            "https://api.example.com/settings/integrations",
            integrationsWebUrl("https://api.example.com:8443", "https://api.example.com"),
        )
        assertEquals(
            "https://api.example.com:8443/settings/integrations",
            integrationsWebUrl("https://api.example.com:8443", "https://api.example.com:8443"),
        )
        assertEquals(
            "https://api.example.com:8443/settings/integrations",
            integrationsWebUrl("https://api.example.com:9999", "https://api.example.com:8443"),
        )
        assertEquals(
            "https://api.example.com/settings/integrations",
            integrationsWebUrl("javascript:alert(1)", "https://api.example.com"),
        )
    }

    @Test
    fun `base with a non-default port never accepts the scheme-default port for an advertised origin`() {
        assertEquals(
            "https://api.health.example:8443/settings/integrations",
            integrationsWebUrl("https://api.health.example", "https://api.health.example:8443"),
        )
        assertEquals(
            "https://api.health.example:8443/settings/integrations",
            integrationsWebUrl("https://api.health.example:443", "https://api.health.example:8443"),
        )
        assertEquals(
            "https://api.health.example:8443/settings/integrations",
            integrationsWebUrl("https://api.health.example:8443", "https://api.health.example:8443"),
        )
    }

    @Test
    fun `parser differential origins are refused or fall back to the configured base`() {
        val base = "https://api.example.com"
        val baseUrl = "https://api.example.com/settings/integrations"
        assertEquals(baseUrl, integrationsWebUrl("https://xn--evil.example", base))
        assertEquals(baseUrl, integrationsWebUrl("https://xn--api-example.com", base))
        assertEquals(baseUrl, integrationsWebUrl("https://api.example.com.", base))
        assertEquals(baseUrl, integrationsWebUrl("https://api%2Eexample.com", base))
        assertEquals(baseUrl, integrationsWebUrl("https://api.example.com ", base))
        assertEquals(baseUrl, integrationsWebUrl("https://api.example.com\n", base))
        assertEquals(baseUrl, integrationsWebUrl("https://api.example.com\u0000", base))
        assertNull(integrationsWebUrl(null, "https://api%2Eexample.com"))
        assertNull(integrationsWebUrl(null, "https://api.example.com\n"))
    }

    @Test
    fun `trusted web url or base falls back to the configured base for a hostile advertised origin`() {
        assertEquals(
            "https://api.health.example/ai-assistant",
            trustedWebAppUrlOrBase("https://evil.example", "https://api.health.example", "ai-assistant"),
        )
        assertEquals(
            "https://api.health.example/examinations/e1",
            trustedWebAppUrlOrBase(
                "https://api.health.example:9999",
                "https://api.health.example",
                "examinations/e1",
            ),
        )
        assertEquals(
            "http://10.0.0.2:8000/examinations/e1",
            trustedWebAppUrlOrBase(
                "http://evil.example:8000",
                "http://10.0.0.2:8000",
                "examinations/e1",
                allowCleartext = true,
            ),
        )
        assertNull(trustedWebAppUrlOrBase("https://evil.example", null, "ai-assistant"))
    }

    @Test
    fun trusted_requires_matching_scheme_host_and_port() {
        assertEquals(
            "https://api.example.com:8443/admin/tenant/access",
            trustedWebAppUrl("https://api.example.com:8443", "https://api.example.com:8443", "admin/tenant/access"),
        )
        assertEquals(
            "https://api.example.com/admin/tenant/access",
            trustedWebAppUrl("https://api.example.com", "https://api.example.com", "admin/tenant/access"),
        )
        assertNull(
            trustedWebAppUrl("https://api.example.com", "https://api.example.com:8443", "admin/tenant/access"),
        )
        assertNull(
            trustedWebAppUrl("https://api.example.com:443", "https://api.example.com:8443", "admin/tenant/access"),
        )
        assertNull(
            trustedWebAppUrl("http://api.example.com", "http://api.example.com:8000", "admin/tenant/access"),
        )
        assertNull(
            trustedWebAppUrl("https://evil.example", "https://api.example.com:8443", "admin/tenant/access"),
        )
        assertNull(trustedWebAppUrl("https://api.example.com", null, "admin/tenant/access"))
        assertNull(
            trustedWebAppUrl("https://user@api.example.com", "https://api.example.com:8443", "admin/tenant/access"),
        )
        assertNull(
            trustedWebAppUrl("https://api.example.com:9999", "https://api.example.com:8443", "admin/tenant/access"),
        )
    }
}
