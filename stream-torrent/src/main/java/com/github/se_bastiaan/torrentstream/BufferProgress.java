package com.github.se_bastiaan.torrentstream;

import java.util.BitSet;
import java.util.HashMap;
import java.util.Map;

/** Tracks the bytes received for the pieces needed before playback can start. */
final class BufferProgress {
    private final int blockSize;
    private final Map<Integer, Piece> pieces = new HashMap<>();
    private long totalBytes;
    private long receivedBytes;
    private int verifiedPieces;

    BufferProgress(int blockSize) {
        this.blockSize = blockSize;
    }

    void addPiece(int index, int size) {
        if (size <= 0 || pieces.containsKey(index)) return;
        pieces.put(index, new Piece(size));
        totalBytes += size;
    }

    boolean blockFinished(int pieceIndex, int blockIndex) {
        Piece piece = pieces.get(pieceIndex);
        if (piece == null || piece.verified || blockSize <= 0 || blockIndex < 0) return false;
        long offset = (long) blockIndex * blockSize;
        if (offset >= piece.size || piece.blocks.get(blockIndex)) return false;
        int bytes = (int) Math.min(blockSize, piece.size - offset);
        piece.blocks.set(blockIndex);
        piece.receivedBytes += bytes;
        receivedBytes += bytes;
        return true;
    }

    void pieceFinished(int index) {
        Piece piece = pieces.get(index);
        if (piece == null || piece.verified) return;
        receivedBytes += piece.size - piece.receivedBytes;
        piece.receivedBytes = piece.size;
        piece.verified = true;
        verifiedPieces++;
    }

    void pieceFailed(int index) {
        Piece piece = pieces.get(index);
        if (piece == null) return;
        receivedBytes -= piece.receivedBytes;
        if (piece.verified) verifiedPieces--;
        piece.receivedBytes = 0;
        piece.verified = false;
        piece.blocks.clear();
    }

    int percent() {
        if (totalBytes == 0 || verifiedPieces == pieces.size()) return 100;
        // The last blocks may have arrived before libtorrent verifies their pieces.
        return Math.min(99, (int) (100.0 * receivedBytes / totalBytes));
    }

    private static final class Piece {
        final int size;
        final BitSet blocks = new BitSet();
        int receivedBytes;
        boolean verified;

        Piece(int size) {
            this.size = size;
        }
    }
}
