package org.popcorntime.web

import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

class ProvidersTest {
    private val hash = "0123456789abcdef0123456789abcdef01234567"

    @Test fun magnetRequiresValidHashAndDropsUnsafeParameters() {
        assertNull(normalizeMagnet("file:///etc/passwd"))
        assertNull(normalizeMagnet("magnet:?xt=urn:btih:invalid"))
        val normalized = normalizeMagnet("magnet:?xt=urn:btih:$hash&xs=http%3A%2F%2F127.0.0.1%2Fsecret&as=file%3A%2F%2F%2Ftmp%2Fx")!!
        assertEquals("magnet:?xt=urn:btih:$hash", normalized)
    }

    @Test fun trackersMustHavePublicPinnedAddresses() {
        val raw = "magnet:?xt=urn:btih:$hash" +
            "&tr=udp%3A%2F%2F127.0.0.1%3A80%2Fannounce" +
            "&tr=udp%3A%2F%2F100.64.0.1%3A80%2Fannounce" +
            "&tr=udp%3A%2F%2F8.8.8.8%3A6969%2Fannounce"
        val normalized = URLDecoder.decode(normalizeMagnet(raw)!!, StandardCharsets.UTF_8)
        assertFalse(normalized.contains("127.0.0.1"))
        assertFalse(normalized.contains("100.64.0.1"))
        assertTrue(normalized.contains("udp://8.8.8.8:6969/announce"))
    }

    @Test fun rejectsSpecialNetworks() {
        listOf("127.0.0.1", "10.1.2.3", "100.100.1.1", "169.254.169.254", "172.16.0.1",
            "192.168.1.1", "198.18.0.1", "192.0.2.1", "203.0.113.1", "224.0.0.1",
            "::1", "fd00::1", "fe80::1", "2001:db8::1", "2002:7f00:1::1").forEach {
            assertFalse(it, isPublicAddress(InetAddress.getByName(it)))
        }
        listOf("8.8.8.8", "2606:4700:4700::1111").forEach {
            assertTrue(it, isPublicAddress(InetAddress.getByName(it)))
        }
    }
}
