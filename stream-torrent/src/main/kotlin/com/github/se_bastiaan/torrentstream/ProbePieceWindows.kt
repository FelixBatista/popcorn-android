// SPDX-License-Identifier: GPL-3.0-or-later
package com.github.se_bastiaan.torrentstream

import java.io.IOException

/**
 * Tracks bounded, independent windows for short demuxer probes. The caller
 * synchronizes access and handles the native piece priorities.
 */
internal class ProbePieceWindows(
    private val fileOffset: Long,
    private val fileSize: Long,
    private val pieceLength: Int,
) {
    private data class Window(val end: Long, var pieces: IntRange)

    private val firstPiece: Long
    private val windows = mutableMapOf<Long, Window>()
    private var sequence = 0L

    init {
        require(fileOffset >= 0 && fileSize > 0 && fileOffset <= Long.MAX_VALUE - fileSize)
        require(pieceLength > 0)
        firstPiece = fileOffset / pieceLength
        require((fileOffset + fileSize - 1) / pieceLength - firstPiece < Int.MAX_VALUE)
    }

    private fun pieceAt(offset: Long): Int = ((fileOffset + offset) / pieceLength - firstPiece).toInt()

    private fun piecesAt(offset: Long, end: Long): IntRange {
        if (offset >= end) return IntRange.EMPTY
        val first = pieceAt(offset)
        val last = minOf(pieceAt(end - 1).toLong(), first.toLong() + MAX_PIECES - 1).toInt()
        return first..last
    }

    @Throws(IOException::class)
    fun open(start: Long, length: Long): Long {
        require(start in 0..fileSize && length >= 0)
        if (windows.size >= MAX_WINDOWS) throw IOException("Too many concurrent torrent probes")
        val end = start + minOf(length, fileSize - start)
        val id = ++sequence
        windows[id] = Window(end, piecesAt(start, end))
        return id
    }

    fun pieces(id: Long): IntRange = windows[id]?.pieces ?: IntRange.EMPTY

    /** Returns the previous window so the caller can release unused priorities. */
    fun move(id: Long, offset: Long): IntRange {
        val window = windows[id] ?: return IntRange.EMPTY
        require(offset >= 0 && offset <= window.end)
        val previous = window.pieces
        window.pieces = piecesAt(offset, window.end)
        return previous
    }

    fun close(id: Long): IntRange = windows.remove(id)?.pieces ?: IntRange.EMPTY

    operator fun contains(piece: Int): Boolean = windows.values.any { piece in it.pieces }

    private companion object {
        const val MAX_PIECES = 4
        const val MAX_WINDOWS = 16
    }
}
