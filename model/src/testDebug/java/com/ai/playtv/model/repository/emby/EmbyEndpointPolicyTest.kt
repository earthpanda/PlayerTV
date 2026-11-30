package com.ai.playtv.model.repository.emby

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbyEndpointPolicyTest {
    private fun reason(address: String, confirmed: Boolean = false): EmbyConnectError? =
        (EmbyEndpointPolicy.normalize(address, confirmed).exceptionOrNull() as? EmbyConnectException)?.reason

    @Test fun httpsIsDefaultAndWebSuffixIsDropped() {
        assertEquals("https://emby.example.com", EmbyEndpointPolicy.normalize("emby.example.com", false).getOrThrow())
        assertEquals("https://emby.example.com:8920/emby",
            EmbyEndpointPolicy.normalize(" https://Emby.Example.com:8920/emby/web/index.html ", false).getOrThrow())
    }

    @Test fun localHttpNeedsExplicitSchemeAndConfirmation() {
        assertEquals(EmbyConnectError.HTTP_CONFIRM, reason("http://192.168.1.20:8096"))
        assertTrue(EmbyEndpointPolicy.needsLocalHttpConfirmation("http://192.168.1.20:8096/web/"))
        assertEquals("http://192.168.1.20:8096", EmbyEndpointPolicy.normalize("http://192.168.1.20:8096/web/", true).getOrThrow())
        assertEquals("http://nas.local:8096", EmbyEndpointPolicy.normalize("http://NAS.local:8096", true).getOrThrow())
        // Without a scheme the address is HTTPS, never silently downgraded.
        assertEquals("https://192.168.1.20:8096", EmbyEndpointPolicy.normalize("192.168.1.20:8096", false).getOrThrow())
    }

    @Test fun publicHttpIsRefusedEvenWhenConfirmed() {
        assertEquals(EmbyConnectError.HTTP_PUBLIC, reason("http://emby.example.com", confirmed = true))
        assertEquals(EmbyConnectError.HTTP_PUBLIC, reason("http://8.8.8.8:8096", confirmed = true))
        assertEquals(EmbyConnectError.HTTP_PUBLIC, reason("http://172.32.0.1", confirmed = true))
        assertEquals(EmbyConnectError.HTTP_PUBLIC, reason("http://192.168.1.020", confirmed = true))
        assertFalse(EmbyEndpointPolicy.needsLocalHttpConfirmation("http://emby.example.com"))
    }

    @Test fun malformedAddressesAreInvalid() {
        listOf("", "ftp://192.168.1.2", "http://user:pw@192.168.1.2", "https://h/x?y=1", "https://h/#a",
            "https://h/a/../b", "http://192.168.1.2 :8096", "://host").forEach {
            assertEquals(it, EmbyConnectError.INVALID_ADDRESS, reason(it, confirmed = true))
        }
    }

    @Test fun localHostRanges() {
        listOf("localhost", "10.0.0.1", "127.0.0.1", "169.254.3.4", "172.16.0.1", "172.31.255.255", "192.168.0.1",
            "box.local", "[::1]", "fe80::1", "fd12:3456::1").forEach { assertTrue(it, EmbyEndpointPolicy.isLocalHost(it)) }
        listOf("local", "example.com", "172.15.0.1", "192.169.0.1", "11.0.0.1", "2001:db8::1", "fe80::1%wlan0", "::ffff:8.8.8.8")
            .forEach { assertFalse(it, EmbyEndpointPolicy.isLocalHost(it)) }
    }

    @Test fun storedBaseAndOrigin() {
        assertTrue(EmbyEndpointPolicy.isAllowedBase("http://192.168.1.20:8096"))
        assertFalse(EmbyEndpointPolicy.isAllowedBase("http://emby.example.com"))
        assertTrue(EmbyEndpointPolicy.sameOrigin("http://192.168.1.20:8096", "http://192.168.1.20:8096/videos/1/master.m3u8?a=b"))
        assertFalse(EmbyEndpointPolicy.sameOrigin("http://192.168.1.20:8096", "http://192.168.1.21:8096/videos/1"))
        assertTrue(EmbyEndpointPolicy.sameOrigin("https://e.example.com", "https://e.example.com:443/x"))
        assertFalse(EmbyEndpointPolicy.sameOrigin("https://e.example.com", "http://e.example.com/x"))
    }
}
