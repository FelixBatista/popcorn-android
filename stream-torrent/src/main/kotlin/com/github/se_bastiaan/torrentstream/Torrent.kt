/* Copyright (C) 2015-2018 Sébastiaan (github.com/se-bastiaan)
 * Licensed under the Apache License, Version 2.0. See third_party/Apache-2.0.txt.
 */
package com.github.se_bastiaan.torrentstream

import com.github.se_bastiaan.torrentstream.listeners.TorrentListener
import java.io.File
import java.io.RandomAccessFile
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
import org.popcorntime.shared.AdaptiveBufferPolicy
import org.popcorntime.shared.StorageReserve
import org.popcorntime.shared.ContiguousPieces
import org.popcorntime.shared.TorrentFiles
import org.popcorntime.shared.TorrentPieceBudget
import org.popcorntime.shared.StartupBufferPolicy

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
    private val urgentPieces = mutableSetOf<Int>()
    private val playbackPieces = mutableSetOf<Int>()
    private var probeWindows: ProbePieceWindows? = null
    private var priorityCursor = 0
    private var contiguousPieces: ContiguousPieces? = null
    private var lastPublishedContiguousBytes = -1L
    private val streams = mutableListOf<WeakReference<VerifiedTorrentReader>>()
    private var readGeneration = 0L
    private var verifiedBytes = 0L
    private var readPosition = 0L
    private var bufferPolicy = AdaptiveBufferPolicy()
    private var bitrateBytesPerSecond: Long? = null
    private var manuallyPaused = false
    private var storageSuspended = false
    private var availableStorage = 0L
    private var priorityWindowBytes = PRIORITY_WINDOW_BYTES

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

    /** A short probe at the file end must not move the main playback window. */
    @JvmOverloads @Synchronized @Throws(IOException::class)
    fun getVideoStream(start: Long = 0, length: Long = videoSize - start, probe: Boolean = false): VerifiedTorrentReader {
        require(start in 0..selectedFileSize && length >= 0)
        val windows = if (probe) probeWindows else null
        val probeId = windows?.open(start, length)
        val file = try { RandomAccessFile(videoFile, "r") } catch (error: IOException) {
            if (probeId != null) windows?.close(probeId)
            throw error
        }
        val generation = if (probe) readGeneration else ++readGeneration
        if (probeId != null) prioritizeProbePieces(windows.pieces(probeId))
        else if (!probe) setInterestedBytes(start)
        val stream = VerifiedTorrentReader(file, selectedFileSize, start, length, ::getPieceEnd, ::hasBytes,
            onPosition = { offset ->
                synchronized(this) {
                    if (!closed && probeId != null && probeWindows === windows) {
                        val previous = windows.move(probeId, offset)
                        releaseProbePieces(previous)
                        prioritizeProbePieces(windows.pieces(probeId))
                    } else if (!probe && generation == readGeneration && !closed) {
                        readPosition = offset
                        val index = if (pieceLength > 0) ((selectedFileOffset + offset) / pieceLength).toInt() - firstPieceIndex else -1
                        if (index != interestedPieceIndex && offset < selectedFileSize) setInterestedBytes(offset)
                    }
                }
            },
            onClosed = {
                if (probeId != null) synchronized(this) {
                    if (probeWindows === windows) releaseProbePieces(windows.close(probeId))
                }
            })
        streams.add(WeakReference(stream))
        return stream
    }

    @Synchronized fun resume() {
        manuallyPaused = false
        if (checkStorage()) torrentHandle.resume()
    }
    @Synchronized fun pause() {
        manuallyPaused = true
        torrentHandle.pause()
    }

    /** Called on the torrent worker before starting and periodically while streaming. */
    @Synchronized fun checkStorage(): Boolean {
        if (closed) return false
        availableStorage = try { File(torrentHandle.savePath()).usableSpace } catch (_: SecurityException) { 0 }
        val low = !StorageReserve.canWrite(availableStorage)
        if (low && !storageSuspended) {
            storageSuspended = true
            torrentHandle.pause()
        } else if (!low && storageSuspended) {
            storageSuspended = false
            if (!manuallyPaused) torrentHandle.resume()
        }
        return !low
    }

    @Synchronized fun setPlaybackBitrate(bytesPerSecond: Long?) {
        bitrateBytesPerSecond = bytesPerSecond?.takeIf { it > 0 }
    }

    @Synchronized fun recordPlaybackStall() {
        bufferPolicy.stall(System.nanoTime() / 1_000_000)
    }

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
        if (selectedFileIndex != selected) {
            bitrateBytesPerSecond = null
            bufferPolicy = AdaptiveBufferPolicy()
            priorityWindowBytes = PRIORITY_WINDOW_BYTES
        }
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
        piecesToPrepare = initialPieceCount()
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
        // The startup reserve is intentionally small. The playback window grows independently.
        piecesToPrepare = initialPieceCount()
        val count = lastPieceIndex - firstPieceIndex + 1
        val present = BooleanArray(count)
        hasPieces = present
        urgentPieces.clear()
        playbackPieces.clear()
        probeWindows = ProbePieceWindows(selectedFileOffset, selectedFileSize, pieceLength)
        priorityCursor = 0
        val completed = torrentHandle.status(TorrentHandle.QUERY_PIECES).pieces()
        for (i in present.indices) {
            val piece = firstPieceIndex + i
            present[i] = if (piece < completed.size()) completed.getBit(piece) else torrentHandle.havePiece(piece)
        }
        verifiedBytes = present.indices.filter { present[it] }.sumOf { bytesInSelectedPiece(it) }
        readPosition = 0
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
        if (checkStorage() && !manuallyPaused) torrentHandle.resume()
        listener?.onStreamStarted(this)
        if (pending.isEmpty()) finishPreparation() else sendStreamProgress()
    }

    private fun initialPieceCount(): Int =
        StartupBufferPolicy.pieceCount(prepareSize, selectedFileSize, pieceLength, selectedFileOffset)

    private fun finishPreparation() {
        resetPriorities()
        urgentPieces.clear()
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
        if (closed) return
        checkStorage()
        if (state == State.STREAMING) {
            sendStreamProgressIfDue()
            return
        }
        if (state != State.STARTING) return
        val pending = preparePieces ?: return
        try {
            var changed = false
            val iterator = pending.iterator()
            while (iterator.hasNext()) {
                val piece = iterator.next()
                if (torrentHandle.havePiece(piece)) {
                    val index = piece - firstPieceIndex
                    if (hasPieces?.get(index) == false) {
                        hasPieces?.set(index, true)
                        verifiedBytes += bytesInSelectedPiece(index)
                    }
                    bufferProgress?.pieceFinished(piece)
                    iterator.remove()
                    changed = true
                }
            }
            if (pending.isEmpty()) finishPreparation() else if (changed) sendStreamProgress() else sendStreamProgressIfDue()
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
        if (!present[index] && !closed && torrentHandle.havePiece(index + firstPieceIndex)) markPresent(index)
        return present[index]
    }

    private fun markPresent(index: Int) {
        val present = hasPieces ?: return
        if (!present[index]) {
            present[index] = true
            verifiedBytes += bytesInSelectedPiece(index)
        }
        urgentPieces.remove(index)
        playbackPieces.remove(index)
    }

    private fun bytesInSelectedPiece(index: Int): Long {
        val start = (firstPieceIndex.toLong() + index) * pieceLength
        return (minOf(start + pieceLength, selectedFileOffset + selectedFileSize) -
            maxOf(start, selectedFileOffset)).coerceAtLeast(0)
    }

    @Synchronized
    fun setInterestedBytes(bytes: Long) {
        val present = hasPieces ?: return
        if (closed || bytes < 0 || bytes >= selectedFileSize) return
        val index = ((selectedFileOffset + bytes) / pieceLength).toInt() - firstPieceIndex
        if (index !in present.indices) return
        if (index != interestedPieceIndex) {
            val iterator = urgentPieces.iterator()
            while (iterator.hasNext()) {
                val i = iterator.next()
                if (i < present.size - 2 && probeWindows?.contains(i) != true) {
                    torrentHandle.resetPieceDeadline(i + firstPieceIndex)
                    torrentHandle.piecePriority(i + firstPieceIndex, Priority.DEFAULT)
                    iterator.remove()
                }
            }
        }
        readPosition = bytes
        interestedPieceIndex = index
        priorityCursor = index
        prioritizeWindow()
        prioritizeFileEnd()
    }

    @JvmOverloads @Synchronized
    fun hasInterestedBytes(nextPieces: Int = 5): Boolean {
        val present = hasPieces ?: return false
        val end = minOf(present.size.toLong(), interestedPieceIndex.toLong() + 5 + nextPieces).toInt()
        return (interestedPieceIndex until end).all { present[it] }
    }

    private fun prioritizePiece(index: Int, deadlineMs: Int) {
        val present = hasPieces ?: return
        if (index in urgentPieces || present[index]) return
        val piece = index + firstPieceIndex
        torrentHandle.piecePriority(piece, Priority.TOP_PRIORITY)
        torrentHandle.setPieceDeadline(piece, deadlineMs)
        urgentPieces.add(index)
    }

    private fun prioritizeWindow() {
        val present = hasPieces ?: return
        while (priorityCursor < present.size && present[priorityCursor]) priorityCursor++
        val window = TorrentPieceBudget.count(priorityWindowBytes, pieceLength, 4, 24)
        val wanted = ArrayList<Int>(window)
        for (i in priorityCursor until present.size) {
            if (!present[i]) {
                wanted.add(i)
                if (wanted.size >= window) break
            }
        }
        playbackPieces.clear()
        playbackPieces.addAll(wanted)
        // Keep the file-end probes urgent while releasing abandoned window pieces.
        val iterator = urgentPieces.iterator()
        while (iterator.hasNext()) {
            val index = iterator.next()
            if (index < present.size - 2 && index !in playbackPieces && probeWindows?.contains(index) != true) {
                torrentHandle.resetPieceDeadline(index + firstPieceIndex)
                torrentHandle.piecePriority(index + firstPieceIndex, Priority.DEFAULT)
                iterator.remove()
            }
        }
        wanted.forEachIndexed { order, index -> prioritizePiece(index, 1000 + order * 200) }
    }

    private fun prioritizeProbePieces(pieces: IntRange) {
        pieces.forEachIndexed { order, index -> prioritizePiece(index, order * 200) }
    }

    /** Release only priorities owned solely by a probe, leaving playback untouched. */
    private fun releaseProbePieces(previous: IntRange) {
        val present = hasPieces ?: return
        if (closed || state != State.STREAMING) return
        for (index in previous) {
            if (index < present.size - 2 && index !in playbackPieces &&
                probeWindows?.contains(index) != true && urgentPieces.remove(index)) {
                torrentHandle.resetPieceDeadline(index + firstPieceIndex)
                torrentHandle.piecePriority(index + firstPieceIndex, Priority.DEFAULT)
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
        markPresent(index)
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
        val nowMs = System.nanoTime() / 1_000_000
        bufferPolicy.verified(nowMs, verifiedBytes)
        val targetWindow = bufferPolicy.targetBytes(nowMs, bitrateBytesPerSecond, PRIORITY_WINDOW_BYTES)
        if (targetWindow != priorityWindowBytes) {
            priorityWindowBytes = targetWindow
            if (state == State.STREAMING) prioritizeWindow()
        }
        val percent = if (selectedFileSize > 0) (100.0 * verifiedBytes / selectedFileSize).toFloat().coerceIn(0f, 100f) else 0f
        lastProgressUpdateNanos = System.nanoTime()
        val contiguous = contiguousPieces?.bytes() ?: 0
        lastPublishedContiguousBytes = contiguous
        target.onStreamProgress(this, StreamStatus(percent, progress.percent(), status.numSeeds(),
            status.downloadPayloadRate(), contiguous, selectedFileSize, verifiedBytes, readableFrom(readPosition), storageSuspended, availableStorage))
    }

    /** Consecutive verified bytes starting at the current reader, including partial pieces. */
    @Synchronized fun readableFrom(offset: Long): Long {
        val present = hasPieces ?: return 0
        if (offset !in 0 until selectedFileSize || pieceLength <= 0) return 0
        var index = ((selectedFileOffset + offset) / pieceLength).toInt() - firstPieceIndex
        if (index !in present.indices) return 0
        val start = offset
        var end = offset
        while (index < present.size && present[index]) {
            end = getPieceEnd(end)
            index++
        }
        return end - start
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
    private fun activeStreams(): List<VerifiedTorrentReader> {
        val result = mutableListOf<VerifiedTorrentReader>()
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
        if (alert.type() == AlertType.PIECE_FINISHED) activeStreams().forEach { it.wake() }
    }

    private companion object {
        const val PRIORITY_WINDOW_BYTES = 8 * 1024 * 1024L
        const val PROGRESS_UPDATE_INTERVAL_NANOS = 1_500_000_000L
    }
}
