package org.popcorntime.shared

import kotlin.test.*

class TorrentFilesTest {
    @Test fun selectsRequestedOrLargestVideo() {
        val names = arrayOf("archive.zip", "one.MKV", "two.mp4", "empty.ts")
        val sizes = longArrayOf(1000, 100, 200, 0)
        assertEquals(1, TorrentFiles.select(names, sizes, 1, true))
        assertEquals(2, TorrentFiles.select(names, sizes, null, true))
        assertEquals(2, TorrentFiles.select(names, sizes, 0, true))
        assertEquals(-1, TorrentFiles.select(arrayOf("readme.txt"), longArrayOf(20), null, true))
        assertEquals(0, TorrentFiles.select(arrayOf("readme.txt"), longArrayOf(20), null, false))
    }

    @Test fun accountsForFilesStartingInsideAPiece() {
        assertEquals(6, TorrentFiles.pieceEnd(10, 30, 16, 0))
        assertEquals(22, TorrentFiles.pieceEnd(10, 30, 16, 6))
        assertEquals(30, TorrentFiles.pieceEnd(10, 30, 16, 22))
        assertEquals(30, TorrentFiles.pieceEnd(10, 30, 16, 30))
        assertFailsWith<IllegalArgumentException> { TorrentFiles.pieceEnd(0, 10, 0, 1) }
    }
}
