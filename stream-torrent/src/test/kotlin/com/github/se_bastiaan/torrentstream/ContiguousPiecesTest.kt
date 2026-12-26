// SPDX-License-Identifier: GPL-3.0-or-later
package com.github.se_bastiaan.torrentstream
import org.junit.Assert.assertEquals
import org.junit.Test
import org.popcorntime.shared.ContiguousPieces

class ContiguousPiecesTest {
    @Test fun excludesGapsAndClampsSharedBoundaryPieces() {
        val pieces = booleanArrayOf(false, true, true, false)
        val prefix = ContiguousPieces(pieces, 100, 125, 320)
        assertEquals(0L, prefix.bytes())
        pieces[0] = true
        assertEquals(275L, prefix.bytes())
        pieces[3] = true
        assertEquals(320L, prefix.bytes())
        assertEquals(320L, prefix.bytes())
    }
    @Test fun handlesAFileInsideOnePiece() {
        val prefix = ContiguousPieces(booleanArrayOf(true), 100, 175, 20)
        assertEquals(20L, prefix.bytes())
    }
}
