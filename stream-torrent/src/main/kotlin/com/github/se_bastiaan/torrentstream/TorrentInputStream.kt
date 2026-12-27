/* Copyright (C) 2015-2018 Sébastiaan (github.com/se-bastiaan)
 * Licensed under the Apache License, Version 2.0. See third_party/Apache-2.0.txt.
 */
package com.github.se_bastiaan.torrentstream

import java.io.InputStream
import java.io.InterruptedIOException
import java.io.IOException
import java.io.RandomAccessFile

/**
 * Seekable, cancellable access to verified bytes. A sparse file's length alone never
 * establishes availability. The same reader can be used by HTTP and direct data sources.
 */
class VerifiedTorrentReader internal constructor(
    private val file: RandomAccessFile,
    val size: Long,
    start: Long,
    length: Long,
    private val pieceEnd: (Long) -> Long,
    private val verified: (Long) -> Boolean,
    private val onPosition: (Long) -> Unit,
    private val onClosed: () -> Unit = {},
) : InputStream() {
    private val monitor = Object()
    private val end = start + minOf(length, size - start)
    private var position = start
    private var verifiedEnd = start
    private var closed = false

    init { require(start in 0..size && length >= 0) }

    fun position(): Long = synchronized(monitor) { position }

    fun seek(offset: Long) = synchronized(monitor) {
        require(offset in 0..end)
        check(!closed)
        position = offset
        verifiedEnd = offset
        onPosition(offset)
        monitor.notifyAll()
    }

    private fun checkOpen() {
        if (closed || Thread.currentThread().isInterrupted) throw InterruptedIOException("Torrent reader cancelled")
    }

    internal fun wake() = synchronized(monitor) { monitor.notifyAll() }

    override fun read(): Int {
        val single = ByteArray(1)
        return if (read(single, 0, 1) < 0) -1 else single[0].toInt() and 0xff
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = synchronized(monitor) {
        if (offset < 0 || length < 0 || offset > buffer.size - length) throw IndexOutOfBoundsException()
        if (length == 0) return@synchronized 0
        checkOpen()
        if (position == end) return@synchronized -1
        while (position >= verifiedEnd) {
            checkOpen()
            if (verified(position)) {
                verifiedEnd = minOf(end, pieceEnd(position))
                break
            }
            try { monitor.wait(250) } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                checkOpen()
            }
        }
        val count = minOf(length.toLong(), end - position, verifiedEnd - position).toInt()
        if (count <= 0) throw IOException("Invalid verified range")
        // A verification alert may precede the disk flush. Retry briefly without
        // ever reporting EOF for an incomplete piece.
        val deadline = System.nanoTime() + 5_000_000_000L
        while (true) {
            checkOpen()
            file.seek(position)
            val read = file.read(buffer, offset, count)
            if (read > 0) {
                val previous = position
                position += read
                if (position >= verifiedEnd && position != previous && position < end) onPosition(position)
                return@synchronized read
            }
            if (System.nanoTime() >= deadline) throw IOException("Verified torrent data was not written")
            try { monitor.wait(20) } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                checkOpen()
            }
        }
        @Suppress("UNREACHABLE_CODE") -1
    }

    override fun skip(count: Long): Long = synchronized(monitor) {
        checkOpen()
        val skipped = count.coerceIn(0, end - position)
        seek(position + skipped)
        skipped
    }

    override fun close() {
        var notifyClosed = false
        try {
            synchronized(monitor) {
                if (!closed) {
                    closed = true
                    notifyClosed = true
                    monitor.notifyAll()
                    file.close()
                }
            }
        } finally {
            // The torrent can hold its own lock while readers are being woken.
            if (notifyClosed) onClosed()
        }
    }

    override fun markSupported() = false
}
