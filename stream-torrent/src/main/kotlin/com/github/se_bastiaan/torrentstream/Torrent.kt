/* Copyright (C) 2015-2018 Sébastiaan (github.com/se-bastiaan)
 * Licensed under the Apache License, Version 2.0. See third_party/Apache-2.0.txt.
 */
package com.github.se_bastiaan.torrentstream

import com.github.se_bastiaan.torrentstream.listeners.TorrentListener
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.lang.ref.WeakReference
import org.libtorrent4j.AlertListener
import org.libtorrent4j.Priority
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.AlertType
import org.libtorrent4j.alerts.BlockFinishedAlert
import org.libtorrent4j.alerts.HashFailedAlert
import org.libtorrent4j.alerts.PieceFinishedAlert
import org.libtorrent4j.alerts.TorrentAlert
import org.popcorntime.shared.BufferProgress
import org.popcorntime.shared.ContiguousPieces
import org.popcorntime.shared.TorrentFiles

/** Controls the selected file and exposes only verified torrent pieces to readers. */
class Torrent(
    val torrentHandle: TorrentHandle,
    private val listener: TorrentListener?,
    private val prepareSize: Long?,
    file: String,
) : AlertListener {
    enum class State { UNKNOWN, RETRIEVING_META, STARTING, STREAMING }

    @Volatile var state = State.RETRIEVING_META
        private set
    var piecesToPrepare: Int? = null
        private set
    var interestedPieceIndex = 0
        private set

    private var selectedFileIndex = -1
    private var firstPieceIndex = 0
    private var lastPieceIndex = 0
    private var selectedFileOffset = 0L
    private var selectedFileSize = 0L
    private var pieceLength = 0
    private var closed = false
    private var bufferProgress: BufferProgress? = null
    private var lastProgressUpdateNanos = 0L
    private var preparePieces: MutableList<Int>? = null
    private var hasPieces: BooleanArray? = null
    private var urgentPieces: BooleanArray? = null
    private var priorityCursor = 0
    private var contiguousPieces: ContiguousPieces? = null
    private var lastPublishedContiguousBytes = -1L
    private val streams = mutableListOf<WeakReference<TorrentInputStream>>()

    val videoFile: File
        get() = File(torrentHandle.savePath(), torrentHandle.torrentFile().files().filePath(selectedFileIndex))

    @get:Synchronized
    val videoSize: Long
        get() = selectedFileSize

    val saveLocation: File
        get() = File(torrentHandle.savePath(), torrentHandle.name)

    init {
        if (file.isEmpty()) setLargestFile() else setSelectedFileIndex(getFileIndexByName(file))
        listener?.onStreamPrepared(this)
    }

    private fun resetPriorities() {
        val priorities = torrentHandle.piecePriorities()
        priorities.fill(Priority.IGNORE)
        if (firstPieceIndex >= 0 && lastPieceIndex < priorities.size) {
            priorities.fill(Priority.DEFAULT, firstPieceIndex, lastPieceIndex + 1)
        }
        torrentHandle.prioritizePieces(priorities)
    }

    @Synchronized internal fun getPieceEnd(offset: Long): Long =
        TorrentFiles.pieceEnd(selectedFileOffset, selectedFileSize, pieceLength, offset)

    @Synchronized @Throws(FileNotFoundException::class)
    fun getVideoStream(): InputStream {
        val stream = TorrentInputStream(this, FileInputStream(videoFile))
        streams.add(WeakReference(stream))
        return stream
    }

    fun resume() = torrentHandle.resume()
    fun pause() = torrentHandle.pause()

    fun getFileIndexByName(file: String): Int {
        val files = torrentHandle.torrentFile().files()
        return (0 until files.numFiles()).firstOrNull { files.filePath(it).endsWith(file) } ?: -1
    }

    fun setLargestFile() = setSelectedFileIndex(-1)

    @Synchronized
    fun setSelectedFileIndex(requestedIndex: Int?) {
        val info = torrentHandle.torrentFile()
        val files = info.files()
        val names = Array(files.numFiles()) { files.fileName(it) }
        val sizes = LongArray(files.numFiles()) { if (files.padFileAt(it)) 0 else files.fileSize(it) }
        val selected = TorrentFiles.select(names, sizes, requestedIndex, false)
        require(selected >= 0) { "Torrent has no non-empty files" }
        val restart = selectedFileIndex != selected && (state == State.STARTING || state == State.STREAMING)
        val priorities = Priority.array(Priority.IGNORE, files.numFiles())
        priorities[selected] = Priority.DEFAULT
        torrentHandle.prioritizeFiles(priorities)
        selectedFileIndex = selected

        // File priorities are applied asynchronously, so use the metadata for boundaries.
        pieceLength = info.pieceLength()
        require(pieceLength > 0) { "Invalid piece length" }
        selectedFileOffset = files.fileOffset(selected)
        selectedFileSize = files.fileSize(selected)
        firstPieceIndex = (selectedFileOffset / pieceLength).toInt()
        lastPieceIndex = ((selectedFileOffset + selectedFileSize - 1) / pieceLength).toInt()
        interestedPieceIndex = 0
        val count = lastPieceIndex - firstPieceIndex + 1
        val target = ((prepareSize ?: 0L) / pieceLength).coerceIn(2L, 20L).toInt()
        piecesToPrepare = minOf(target, maxOf(1, count / 2))
        if (restart) {
            state = State.RETRIEVING_META
            startDownload()
        }
    }

    fun getFileNames(): Array<String> {
        val files = torrentHandle.torrentFile().files()
        return Array(files.numFiles()) { files.fileName(it) }
    }

    @Synchronized
    fun startDownload() {
        if (state == State.STREAMING || state == State.STARTING) return
        state = State.STARTING
        val count = lastPieceIndex - firstPieceIndex + 1
        val present = BooleanArray(count)
        hasPieces = present
        urgentPieces = BooleanArray(count)
        priorityCursor = 0
        val completed = torrentHandle.status(TorrentHandle.QUERY_PIECES).pieces()
        for (i in present.indices) {
            val piece = firstPieceIndex + i
            present[i] = if (piece < completed.size()) completed.getBit(piece) else torrentHandle.havePiece(piece)
        }
        contiguousPieces = ContiguousPieces(present, pieceLength, selectedFileOffset, selectedFileSize)
        lastPublishedContiguousBytes = -1
        val pending = mutableListOf<Int>()
        preparePieces = pending
        val info = torrentHandle.torrentFile()
        val progress = BufferProgress(torrentHandle.status().blockSize())
        bufferProgress = progress
        for (i in present.indices) {
            if (i < (piecesToPrepare ?: 1) && !present[i]) {
                val piece = firstPieceIndex + i
                pending.add(piece)
                progress.addPiece(piece, info.pieceSize(piece))
                prioritizePiece(i, 1000)
            }
        }
        prioritizeFileEnd()
        lastProgressUpdateNanos = 0
        torrentHandle.resume()
        listener?.onStreamStarted(this)
        if (pending.isEmpty()) finishPreparation() else sendStreamProgress()
    }

    private fun finishPreparation() {
        resetPriorities()
        urgentPieces?.fill(false)
        priorityCursor = interestedPieceIndex
        prioritizeWindow()
        prioritizeFileEnd()
        state = State.STREAMING
        sendStreamProgress()
        listener?.onStreamReady(this)
    }

    /** Recover if a piece-finished alert was dropped or arrived before registration. */
    @Synchronized
    fun reconcilePreparation() {
        if (closed || state != State.STARTING) return
        val pending = preparePieces ?: return
        try {
            var changed = false
            val iterator = pending.iterator()
            while (iterator.hasNext()) {
                val piece = iterator.next()
                if (torrentHandle.havePiece(piece)) {
                    hasPieces?.set(piece - firstPieceIndex, true)
                    bufferProgress?.pieceFinished(piece)
                    iterator.remove()
                    changed = true
                }
            }
            if (pending.isEmpty()) finishPreparation() else if (changed) sendStreamProgress()
        } catch (error: RuntimeException) {
            state = State.UNKNOWN
            if (!closed) listener?.onStreamError(this, error)
        }
    }

    @Synchronized
    fun hasBytes(bytes: Long): Boolean {
        val present = hasPieces ?: return false
        if (bytes < 0 || bytes >= selectedFileSize) return false
        val index = ((selectedFileOffset + bytes) / pieceLength).toInt() - firstPieceIndex
        if (index !in present.indices) return false
        if (!present[index] && !closed && torrentHandle.havePiece(index + firstPieceIndex)) present[index] = true
        return present[index]
    }

    @Synchronized
    fun setInterestedBytes(bytes: Long) {
        val present = hasPieces ?: return
        if (closed || bytes < 0 || bytes >= selectedFileSize) return
        val index = ((selectedFileOffset + bytes) / pieceLength).toInt() - firstPieceIndex
        if (index !in present.indices) return
        interestedPieceIndex = index
        priorityCursor = index
        prioritizeWindow()
    }

    @JvmOverloads @Synchronized
    fun hasInterestedBytes(nextPieces: Int = 5): Boolean {
        val present = hasPieces ?: return false
        val end = minOf(present.size.toLong(), interestedPieceIndex.toLong() + 5 + nextPieces).toInt()
        return (interestedPieceIndex until end).all { present[it] }
    }

    private fun prioritizePiece(index: Int, deadlineMs: Int) {
        val present = hasPieces ?: return
        val urgent = urgentPieces ?: return
        if (urgent[index] || present[index]) return
        val piece = index + firstPieceIndex
        torrentHandle.piecePriority(piece, Priority.TOP_PRIORITY)
        torrentHandle.setPieceDeadline(piece, deadlineMs)
        urgent[index] = true
    }

    private fun prioritizeWindow() {
        val present = hasPieces ?: return
        while (priorityCursor < present.size && present[priorityCursor]) priorityCursor++
        val window = (PRIORITY_WINDOW_BYTES / pieceLength).coerceIn(4L, 24L).toInt()
        var pending = 0
        for (i in priorityCursor until present.size) {
            if (!present[i]) {
                prioritizePiece(i, 1000 + pending * 200)
                if (++pending >= window) break
            }
        }
    }

    private fun prioritizeFileEnd() {
        val present = hasPieces ?: return
        for (piece in lastPieceIndex downTo maxOf(firstPieceIndex, lastPieceIndex - 1)) {
            if (!present[piece - firstPieceIndex]) prioritizePiece(piece - firstPieceIndex, 1000)
        }
    }

    private fun pieceFinished(alert: PieceFinishedAlert) {
        val present = hasPieces ?: return
        val pending = preparePieces ?: return
        val index = alert.pieceIndex() - firstPieceIndex
        if (index !in present.indices) return
        present[index] = true
        if (state == State.STARTING && pending.remove(alert.pieceIndex())) {
            bufferProgress?.pieceFinished(alert.pieceIndex())
            if (pending.isEmpty()) finishPreparation() else sendStreamProgressIfDue()
        } else if (state == State.STREAMING && index >= interestedPieceIndex) {
            prioritizeWindow()
        }
        if (state == State.STREAMING) {
            val bytes = contiguousPieces?.bytes() ?: 0
            if (bytes == selectedFileSize && lastPublishedContiguousBytes != bytes) sendStreamProgress()
            else sendStreamProgressIfDue()
        }
    }

    private fun blockFinished(alert: BlockFinishedAlert) {
        if (state == State.STARTING && bufferProgress?.blockFinished(alert.pieceIndex(), alert.blockIndex()) == true) {
            sendStreamProgressIfDue()
        }
    }

    private fun hashFailed(alert: HashFailedAlert) {
        if (state == State.STARTING && preparePieces?.contains(alert.pieceIndex()) == true) {
            bufferProgress?.pieceFailed(alert.pieceIndex())
            sendStreamProgress()
        }
    }

    private fun sendStreamProgressIfDue() {
        if (System.nanoTime() - lastProgressUpdateNanos >= PROGRESS_UPDATE_INTERVAL_NANOS) sendStreamProgress()
    }

    private fun sendStreamProgress() {
        val progress = bufferProgress ?: return
        val target = listener ?: return
        val status = torrentHandle.status()
        val percent = (status.progress() * 100).let { if (it.isNaN()) 0f else it.coerceIn(0f, 100f) }
        lastProgressUpdateNanos = System.nanoTime()
        val contiguous = contiguousPieces?.bytes() ?: 0
        lastPublishedContiguousBytes = contiguous
        target.onStreamProgress(this, StreamStatus(percent, progress.percent(), status.numSeeds(),
            status.downloadPayloadRate(), contiguous, selectedFileSize))
    }

    override fun types() = intArrayOf(AlertType.PIECE_FINISHED.swig(), AlertType.BLOCK_FINISHED.swig(),
        AlertType.HASH_FAILED.swig())

    /** Wake readers before removing the native torrent handle. */
    fun closeStreams() {
        synchronized(this) { closed = true }
        for (stream in activeStreams()) {
            try { stream.close() } catch (_: IOException) { }
        }
    }

    @Synchronized
    private fun activeStreams(): List<TorrentInputStream> {
        val result = mutableListOf<TorrentInputStream>()
        val iterator = streams.iterator()
        while (iterator.hasNext()) {
            val stream = iterator.next().get()
            if (stream == null) iterator.remove() else result.add(stream)
        }
        return result
    }

    override fun alert(alert: Alert<*>) {
        synchronized(this) {
            if (closed || alert !is TorrentAlert<*> || torrentHandle != alert.handle()) return
            when (alert.type()) {
                AlertType.PIECE_FINISHED -> pieceFinished(alert as PieceFinishedAlert)
                AlertType.BLOCK_FINISHED -> blockFinished(alert as BlockFinishedAlert)
                AlertType.HASH_FAILED -> hashFailed(alert as HashFailedAlert)
                else -> Unit
            }
        }
        // Readers may call hasBytes while holding the stream lock.
        if (alert.type() == AlertType.PIECE_FINISHED) activeStreams().forEach { it.alert(alert) }
    }

    private companion object {
        const val PRIORITY_WINDOW_BYTES = 8 * 1024 * 1024L
        const val PROGRESS_UPDATE_INTERVAL_NANOS = 1_500_000_000L
    }
}
