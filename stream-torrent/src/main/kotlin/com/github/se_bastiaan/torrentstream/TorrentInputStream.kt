/* Copyright (C) 2015-2018 Sébastiaan (github.com/se-bastiaan)
 * Licensed under the Apache License, Version 2.0. See third_party/Apache-2.0.txt.
 */
package com.github.se_bastiaan.torrentstream

import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import org.libtorrent4j.AlertListener
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.AlertType

/** Reads only verified pieces. Closing the stream wakes any blocked reader. */
internal class TorrentInputStream(
    private val torrent: Torrent,
    input: InputStream,
) : FilterInputStream(input), AlertListener {
    private val monitor = Object()
    private val fileSize = torrent.videoSize
    private var stopped = false
    private var location = 0L
    private var verifiedStart = -1L
    private var verifiedEnd = -1L

    private fun waitForPiece(offset: Long): Boolean {
        if (offset >= verifiedStart && offset < verifiedEnd) return true
        while (!Thread.currentThread().isInterrupted && !stopped) {
            if (torrent.hasBytes(offset)) {
                verifiedStart = offset
                verifiedEnd = torrent.getPieceEnd(offset)
                return true
            }
            try {
                monitor.wait(1000)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        return false
    }

    override fun read(): Int {
        val single = ByteArray(1)
        return if (read(single, 0, 1) < 0) -1 else single[0].toInt() and 0xff
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = synchronized(monitor) {
        if (offset < 0 || length < 0 || offset > buffer.size - length) throw IndexOutOfBoundsException()
        if (length == 0) return@synchronized 0
        val remaining = fileSize - location
        if (remaining <= 0 || stopped || !waitForPiece(location)) return@synchronized -1
        val count = minOf(length.toLong(), remaining, verifiedEnd - location).toInt()
        repeat(250) {
            if (stopped) return@synchronized -1
            val read = super.read(buffer, offset, count)
            if (read >= 0) {
                location += read
                return@synchronized read
            }
            try {
                monitor.wait(20)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return@synchronized -1
            }
        }
        if (stopped) -1 else throw IOException("Torrent data was not written to disk")
    }

    @Throws(IOException::class)
    override fun close() {
        synchronized(monitor) {
            stopped = true
            monitor.notifyAll()
        }
        super.close()
    }

    override fun skip(count: Long): Long = synchronized(monitor) {
        val skipped = super.skip(count.coerceIn(0, (fileSize - location).coerceAtLeast(0)))
        location += skipped
        skipped
    }

    override fun markSupported() = false
    override fun types() = intArrayOf(AlertType.PIECE_FINISHED.swig())
    override fun alert(alert: Alert<*>) {
        if (alert.type() == AlertType.PIECE_FINISHED) synchronized(monitor) { monitor.notifyAll() }
    }
}
