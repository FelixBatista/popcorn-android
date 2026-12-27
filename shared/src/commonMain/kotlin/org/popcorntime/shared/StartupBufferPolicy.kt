// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.shared

/** Limits the verified prefix needed to open a stream. The playback window grows separately. */
object StartupBufferPolicy {
    const val MAX_START_BYTES = 2L * 1024 * 1024
    const val MAX_START_PIECES = 8

    fun pieceCount(requestedBytes: Long?, fileSize: Long, pieceLength: Int, fileOffset: Long): Int {
        require(fileSize > 0 && pieceLength > 0 && fileOffset >= 0)
        val target = minOf(fileSize, (requestedBytes ?: MAX_START_BYTES).coerceIn(1L, MAX_START_BYTES))
        // A selected file can start partway through a torrent piece.
        val bytesInPieces = fileOffset % pieceLength + target
        val pieces = (bytesInPieces - 1) / pieceLength + 1
        return pieces.coerceAtMost(MAX_START_PIECES.toLong()).toInt()
    }
}
