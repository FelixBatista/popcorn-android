package com.github.se_bastiaan.torrentstream;

/** Tracks verified pieces from the start of the selected file. */
final class ContiguousPieces {
    private final boolean[] pieces;
    private final int pieceLength;
    private final long firstPieceOffset;
    private final long fileSize;
    private int count;

    ContiguousPieces(boolean[] pieces, int pieceLength, long fileOffset, long fileSize) {
        this.pieces = pieces;
        this.pieceLength = pieceLength;
        this.firstPieceOffset = fileOffset % pieceLength;
        this.fileSize = fileSize;
    }

    long bytes() {
        while (count < pieces.length && pieces[count]) count++;
        if (count == 0) return 0;
        return Math.min(fileSize, (long) count * pieceLength - firstPieceOffset);
    }
}
