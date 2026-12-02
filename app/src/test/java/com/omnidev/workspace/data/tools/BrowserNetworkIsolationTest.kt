package com.omnidev.workspace.data.tools

import org.junit.Assert.*
import org.junit.Test

class BrowserNetworkIsolationTest {
    private val domains = setOf("ads.example.com")

    @Test fun `only exact domain and real subdomains are blocked`() {
        assertTrue(BrowserNetworkIsolation.isBlocked("ADS.EXAMPLE.COM.", domains))
        assertTrue(BrowserNetworkIsolation.isBlocked("a.ads.example.com", domains))
        assertFalse(BrowserNetworkIsolation.isBlocked("notads.example.com", domains))
        assertFalse(BrowserNetworkIsolation.isBlocked("ads.example.com.other.net", domains))
        assertFalse(BrowserNetworkIsolation.isBlocked(null, domains))
        assertNull(BrowserNetworkIsolation.normalizeDomain("https://ads.example.com/path"))
    }

    @Test fun `exception applies only to its exact top level site`() {
        val exceptions = setOf("shop.example.com")
        assertFalse(BrowserNetworkIsolation.shouldBlock("ads.example.com", "https://shop.example.com/pay", domains, exceptions))
        assertTrue(BrowserNetworkIsolation.shouldBlock("ads.example.com", "https://other.example.com/", domains, exceptions))
        assertTrue(BrowserNetworkIsolation.shouldBlock("ads.example.com", "https://shop.example.com.other.net/", domains, exceptions))
        assertTrue(BrowserNetworkIsolation.shouldBlock("ads.example.com", "about:blank", domains, exceptions))
        assertTrue(BrowserNetworkIsolation.shouldBlock("ads.example.com", "https://user@shop.example.com/", domains, exceptions))
        assertTrue(BrowserNetworkIsolation.shouldBlock("ads.example.com", "https://shop.example.com/", domains, emptySet()))
    }

    @Test fun `diagnostic origin excludes secrets in urls`() {
        assertEquals("https://example.com:8443", BrowserNetworkIsolation.diagnosticOrigin("https://user:password@example.com:8443/private?token=secret#fragment"))
        assertNull(BrowserNetworkIsolation.diagnosticOrigin("file:///private"))
    }
}
