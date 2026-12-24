package com.github.se_bastiaan.torrentstream;

import org.junit.Test;

import static org.junit.Assert.*;

public class BufferProgressTest {
    @Test public void countsEachBlockOnceAndWaitsForVerification() {
        BufferProgress progress = new BufferProgress(16);
        progress.addPiece(10, 64);
        progress.addPiece(11, 64);
        assertEquals(0, progress.percent());
        assertTrue(progress.blockFinished(10, 0));
        assertEquals(12, progress.percent());
        assertFalse(progress.blockFinished(10, 0));
        assertEquals(12, progress.percent());
        for (int piece = 10; piece <= 11; piece++) {
            for (int block = 0; block < 4; block++) progress.blockFinished(piece, block);
        }
        assertEquals(99, progress.percent());
        progress.pieceFinished(10);
        assertEquals(99, progress.percent());
        progress.pieceFinished(11);
        assertEquals(100, progress.percent());
        assertFalse(progress.blockFinished(11, 0));
        progress.pieceFinished(11);
        assertEquals(100, progress.percent());
    }

    @Test public void accountsForShortBlocksAndAlreadyReceivedBytes() {
        BufferProgress progress = new BufferProgress(16);
        progress.addPiece(4, 20);
        progress.addPiece(5, 32);
        progress.blockFinished(4, 1);
        assertEquals(7, progress.percent());
        progress.pieceFinished(4);
        assertEquals(38, progress.percent());
        progress.pieceFinished(5);
        assertEquals(100, progress.percent());
    }

    @Test public void discardsFailedPiecesAndIgnoresUnrelatedBlocks() {
        BufferProgress progress = new BufferProgress(16);
        progress.addPiece(3, 32);
        assertFalse(progress.blockFinished(2, 0));
        assertFalse(progress.blockFinished(3, -1));
        assertFalse(progress.blockFinished(3, 2));
        progress.blockFinished(3, 0);
        assertEquals(50, progress.percent());
        progress.pieceFailed(3);
        assertEquals(0, progress.percent());
        assertTrue(progress.blockFinished(3, 0));
        progress.pieceFinished(3);
        assertEquals(100, progress.percent());
    }

    @Test public void supportsMissingBlockSizeAndCachedPieces() {
        BufferProgress progress = new BufferProgress(0);
        assertEquals(100, progress.percent());
        progress.addPiece(1, 100);
        assertFalse(progress.blockFinished(1, 0));
        assertEquals(0, progress.percent());
        progress.pieceFinished(1);
        assertEquals(100, progress.percent());
    }
}
