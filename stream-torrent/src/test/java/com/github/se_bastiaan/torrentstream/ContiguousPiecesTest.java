package com.github.se_bastiaan.torrentstream;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class ContiguousPiecesTest {
    @Test public void excludesGapsAndClampsSharedBoundaryPieces() {
        boolean[] pieces = {false, true, true, false};
        ContiguousPieces prefix = new ContiguousPieces(pieces, 100, 125, 320);
        assertEquals(0, prefix.bytes());
        pieces[0] = true;
        assertEquals(275, prefix.bytes());
        pieces[3] = true;
        assertEquals(320, prefix.bytes());
        assertEquals(320, prefix.bytes());
    }

    @Test public void handlesAFileInsideOnePiece() {
        ContiguousPieces prefix = new ContiguousPieces(new boolean[]{true}, 100, 175, 20);
        assertEquals(20, prefix.bytes());
    }
}
