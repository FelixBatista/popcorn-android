package org.popcorntime.shared

/** Tracks received blocks until every required piece has been verified. */
class BufferProgress(private val blockSize: Int) {
    private data class Piece(val size: Int) {
        var received = 0
        var verified = false
        val blocks = mutableSetOf<Int>()
    }

    private val pieces = mutableMapOf<Int, Piece>()
    private var totalBytes = 0L
    private var receivedBytes = 0L
    private var verifiedPieces = 0

    fun addPiece(index: Int, size: Int) {
        if (size <= 0 || index in pieces) return
        pieces[index] = Piece(size)
        totalBytes += size
    }

    fun blockFinished(pieceIndex: Int, blockIndex: Int): Boolean {
        val piece = pieces[pieceIndex] ?: return false
        if (piece.verified || blockSize <= 0 || blockIndex < 0) return false
        val offset = blockIndex.toLong() * blockSize
        if (offset >= piece.size || !piece.blocks.add(blockIndex)) return false
        val bytes = minOf(blockSize.toLong(), piece.size - offset).toInt()
        piece.received += bytes
        receivedBytes += bytes
        return true
    }

    fun pieceFinished(index: Int) {
        val piece = pieces[index] ?: return
        if (piece.verified) return
        receivedBytes += piece.size - piece.received
        piece.received = piece.size
        piece.verified = true
        verifiedPieces++
    }

    fun pieceFailed(index: Int) {
        val piece = pieces[index] ?: return
        receivedBytes -= piece.received
        if (piece.verified) verifiedPieces--
        piece.received = 0
        piece.verified = false
        piece.blocks.clear()
    }

    fun percent(): Int =
        if (totalBytes == 0L || verifiedPieces == pieces.size) 100
        else minOf(99, (100.0 * receivedBytes / totalBytes).toInt())
}

/** Counts only the verified contiguous prefix of a file. */
class ContiguousPieces(
    private val pieces: BooleanArray,
    private val pieceLength: Int,
    fileOffset: Long,
    private val fileSize: Long,
) {
    private val firstPieceOffset = fileOffset % pieceLength
    private var count = 0

    fun bytes(): Long {
        while (count < pieces.size && pieces[count]) count++
        if (count == 0) return 0
        return minOf(fileSize, count.toLong() * pieceLength - firstPieceOffset)
    }
}
