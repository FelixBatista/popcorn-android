// SPDX-License-Identifier: GPL-3.0-or-later
package com.github.se_bastiaan.torrentstream

import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class ProbePieceWindowsTest {
    @Test fun overlappingProbesKeepTheirOwnBoundedWindows() {
        val windows = ProbePieceWindows(fileOffset = 5, fileSize = 100, pieceLength = 10)
        val first = windows.open(12, 50)
        val second = windows.open(35, 10)
        assertEquals(1..4, windows.pieces(first))
        assertEquals(4..4, windows.pieces(second))
        assertEquals(1..4, windows.move(first, 35))
        assertEquals(4..6, windows.pieces(first))
        assertFalse(1 in windows)
        assertTrue(4 in windows)
        assertEquals(4..6, windows.close(first))
        assertTrue(4 in windows)
        assertFalse(5 in windows)
        windows.close(second)
        assertFalse(4 in windows)
    }

    @Test fun windowsRespectRangeEndAndLargeOffsets() {
        val windows = ProbePieceWindows((1L shl 33) + 3, 100, 8)
        val id = windows.open(4, 3)
        assertEquals(0..1, windows.pieces(id))
        windows.move(id, 7)
        assertTrue(windows.pieces(id).isEmpty())
        val atEnd = windows.open(100, Long.MAX_VALUE)
        assertTrue(windows.pieces(atEnd).isEmpty())
        val clipped = windows.open(95, Long.MAX_VALUE)
        assertEquals(12..12, windows.pieces(clipped))
    }

    @Test fun concurrentProbeCountIsBoundedAndClosingReleasesCapacity() {
        val windows = ProbePieceWindows(0, 100, 10)
        val ids = List(16) { windows.open(0, 100) }
        try {
            windows.open(0, 100)
            fail("Expected the concurrent probe limit")
        } catch (_: IOException) { }
        windows.close(ids.first())
        assertFalse(windows.pieces(windows.open(10, 10)).isEmpty())
    }
}
