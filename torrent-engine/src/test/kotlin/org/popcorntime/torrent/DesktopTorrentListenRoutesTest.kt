package org.popcorntime.torrent

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.net.InetAddress

class DesktopTorrentListenRoutesTest {
    private val ipv4 = InetAddress.getByAddress(byteArrayOf(192.toByte(), 0, 2, 1))
    private val ipv6 = InetAddress.getByName("2001:db8::1")

    @Test fun selectsOneEphemeralEndpointPerRoutedFamily() {
        val calls = mutableListOf<TorrentListenRoutes.Family>()
        val endpoints = TorrentListenRoutes.listenInterfaces { family ->
            calls.add(family)
            if (family == TorrentListenRoutes.Family.IPV4) ipv4 else ipv6
        }
        assertEquals(TorrentListenRoutes.Family.entries.toList(), calls)
        assertEquals("192.0.2.1:0,[${ipv6.hostAddress}]:0", endpoints)
    }

    @Test fun unavailableFamilyDoesNotAddWildcardListeners() {
        assertEquals("192.0.2.1:0", TorrentListenRoutes.listenInterfaces { family ->
            if (family == TorrentListenRoutes.Family.IPV4) ipv4 else throw IOException("no route")
        })
        assertEquals("[${ipv6.hostAddress}]:0", TorrentListenRoutes.listenInterfaces { family ->
            if (family == TorrentListenRoutes.Family.IPV6) ipv6 else throw SecurityException()
        })
        assertNull(TorrentListenRoutes.listenInterfaces { throw IOException("no route") })
    }

    @Test fun unusableOrMismatchedAddressesPreserveDefaultFallback() {
        val unusable = listOf("0.0.0.0", "127.0.0.1", "169.254.1.1", "224.0.0.1", "::", "::1", "fe80::1", "ff02::1")
        for (host in unusable) {
            val address = InetAddress.getByName(host)
            assertNull(host, TorrentListenRoutes.listenInterfaces { address })
        }
        assertNull(TorrentListenRoutes.listenInterfaces { family ->
            if (family == TorrentListenRoutes.Family.IPV4) ipv6 else ipv4
        })
    }
}
