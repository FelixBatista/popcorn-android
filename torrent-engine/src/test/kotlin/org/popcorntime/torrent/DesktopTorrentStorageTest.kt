package org.popcorntime.torrent

import org.junit.Assert.assertThrows
import org.junit.Test
import org.popcorntime.shared.StorageReserve
import java.io.File

class DesktopTorrentStorageTest {
    @Test fun refusesToWriteBelowReserve() {
        val directory = object : File(System.getProperty("java.io.tmpdir")) {
            override fun getUsableSpace(): Long = StorageReserve.MIN_FREE_BYTES - 1
        }
        DesktopTorrent("magnet:?xt=urn:btih:0000000000000000000000000000000000000000", directory).use { engine ->
            assertThrows(TorrentStorageException::class.java) { engine.start() }
        }
    }
}
