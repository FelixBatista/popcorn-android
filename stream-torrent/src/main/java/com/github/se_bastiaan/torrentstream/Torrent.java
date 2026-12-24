/*
 * Copyright (C) 2015-2018 Sébastiaan (github.com/se-bastiaan)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.github.se_bastiaan.torrentstream;

import android.util.Log;

import org.libtorrent4j.AlertListener;
import org.libtorrent4j.FileStorage;
import org.libtorrent4j.PieceIndexBitfield;
import org.libtorrent4j.Priority;
import org.libtorrent4j.TorrentFlags;
import org.libtorrent4j.TorrentHandle;
import org.libtorrent4j.TorrentInfo;
import org.libtorrent4j.TorrentStatus;
import org.libtorrent4j.alerts.Alert;
import org.libtorrent4j.alerts.AlertType;
import org.libtorrent4j.alerts.BlockFinishedAlert;
import org.libtorrent4j.alerts.HashFailedAlert;
import org.libtorrent4j.alerts.PieceFinishedAlert;
import org.libtorrent4j.alerts.TorrentAlert;
import com.github.se_bastiaan.torrentstream.listeners.TorrentListener;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;

public class Torrent implements AlertListener {

    private final static Integer MAX_PREPARE_COUNT = 20;
    private final static Integer MIN_PREPARE_COUNT = 2;
    private final static Integer DEFAULT_PREPARE_COUNT = 5;
    private static final long PRIORITY_WINDOW_BYTES = 8 * 1024 * 1024L;

    public enum State {UNKNOWN, RETRIEVING_META, STARTING, STREAMING}

    private Integer piecesToPrepare;
    private Integer lastPieceIndex;
    private Integer firstPieceIndex;
    private Integer selectedFileIndex = -1;
    private Integer interestedPieceIndex = 0;
    private long selectedFileOffset;
    private long selectedFileSize;
    private int pieceLength;
    private boolean closed;

    private BufferProgress bufferProgress;
    private long lastProgressUpdateNanos;
    private static final long PROGRESS_UPDATE_INTERVAL_NANOS = 1_500_000_000L;
    private List<Integer> preparePieces;
    private boolean[] hasPieces;
    private boolean[] urgentPieces;
    private int priorityCursor;
    private ContiguousPieces contiguousPieces;
    private long lastPublishedContiguousBytes = -1;

    private List<WeakReference<TorrentInputStream>> torrentStreamReferences;

    private State state = State.RETRIEVING_META;

    private final TorrentHandle torrentHandle;
    private final TorrentListener listener;
    private final Long prepareSize;

    /**
     * The constructor for a new Torrent
     * <p/>
     * First the largest file in the download is selected as the file for playback
     * <p/>
     * After setting this priority, the first and last index of the pieces that make up this file are determined.
     * And last: amount of pieces that are needed for playback are calculated (needed for playback means: make up 10 megabyte of the file)
     *
     * @param torrentHandle jlibtorrent TorrentHandle
     */
    public Torrent(TorrentHandle torrentHandle, TorrentListener listener, Long prepareSize, String file) {
        this.torrentHandle = torrentHandle;
        this.listener = listener;

        this.prepareSize = prepareSize;

        torrentStreamReferences = new ArrayList<>();

        if (file.equals("")) {
            setLargestFile();
        } else {
            setSelectedFileIndex(getFileIndexByName(file));
        }

        if (this.listener != null) {
            this.listener.onStreamPrepared(this);
        }
    }

    /**
     * Reset piece priorities of selected file to normal
     */
    private void resetPriorities() {
        Priority[] priorities = torrentHandle.piecePriorities();
        Arrays.fill(priorities, Priority.IGNORE);
        if (firstPieceIndex >= 0 && lastPieceIndex < priorities.length) {
            Arrays.fill(priorities, firstPieceIndex, lastPieceIndex + 1, Priority.DEFAULT);
        }
        torrentHandle.prioritizePieces(priorities);
    }

    /**
     * Get LibTorrent torrent handle of this torrent
     *
     * @return {@link TorrentHandle}
     */
    public TorrentHandle getTorrentHandle() {
        return torrentHandle;
    }

    public File getVideoFile() {
        return new File(torrentHandle.savePath() + "/" + torrentHandle.torrentFile().files().filePath(selectedFileIndex));
    }

    /** The on-disk file can still be sparse or awaiting a write when playback starts. */
    public synchronized long getVideoSize() {
        return selectedFileSize;
    }

    /** Exclusive end of the piece containing a selected-file offset. */
    synchronized long getPieceEnd(long offset) {
        long remaining = pieceLength - (selectedFileOffset + offset) % pieceLength;
        return Math.min(selectedFileSize, offset + remaining);
    }

    /**
     * Get an InputStream for the video file.
     * Read is be blocked until the requested piece(s) is downloaded.
     *
     * @return {@link InputStream}
     */
    public synchronized InputStream getVideoStream() throws FileNotFoundException {
        File file = getVideoFile();
        TorrentInputStream inputStream = new TorrentInputStream(this, new FileInputStream(file));
        torrentStreamReferences.add(new WeakReference<>(inputStream));

        return inputStream;
    }

    /**
     * Get the location of the file that is being downloaded
     *
     * @return {@link File} The file location
     */
    public File getSaveLocation() {
        return new File(torrentHandle.savePath() + "/" + torrentHandle.getName());
    }

    /**
     * Resume the torrent download
     */
    public void resume() {
        torrentHandle.resume();
    }

    /**
     * Pause the torrent download
     */
    public void pause() {
        torrentHandle.pause();
    }

    public Integer getFileIndexByName(String file)
    {
        TorrentInfo torrentInfo = torrentHandle.torrentFile();
        FileStorage fileStorage = torrentInfo.files();
        for (int i = 0; i < fileStorage.numFiles(); i++) {
            String filePath = fileStorage.filePath(i);
            if (filePath.endsWith(file)) {
                Log.d("FILES", file + " ::" + filePath);
                return i;
            }
        }
        return -1;
    }

    /**
     * Set the selected file index to the largest file in the torrent
     */
    public void setLargestFile() {
        setSelectedFileIndex(-1);
    }

    /**
     * Set the index of the file that should be downloaded
     * If the given index is -1, then the largest file is chosen
     *
     * @param selectedFileIndex {@link Integer} Index of the file
     */
    public synchronized void setSelectedFileIndex(Integer requestedIndex) {
        TorrentInfo info = torrentHandle.torrentFile();
        FileStorage files = info.files();
        int selected = requestedIndex == null ? -1 : requestedIndex;
        if (selected < 0 || selected >= files.numFiles() || files.fileSize(selected) == 0) {
            selected = -1;
            long largest = 0;
            for (int i = 0; i < files.numFiles(); i++) {
                if (files.fileSize(i) > largest) {
                    largest = files.fileSize(i);
                    selected = i;
                }
            }
        }
        if (selected < 0) throw new IllegalArgumentException("Torrent has no non-empty files");
        boolean restart = selectedFileIndex != selected && (state == State.STARTING || state == State.STREAMING);
        Priority[] priorities = Priority.array(Priority.IGNORE, files.numFiles());
        priorities[selected] = Priority.DEFAULT;
        torrentHandle.prioritizeFiles(priorities);
        selectedFileIndex = selected;

        // Files can begin in the middle of a piece. Derive their range from
        // metadata, because file-priority changes are asynchronous in libtorrent.
        pieceLength = info.pieceLength();
        selectedFileOffset = files.fileOffset(selected);
        selectedFileSize = files.fileSize(selected);
        firstPieceIndex = (int) (selectedFileOffset / pieceLength);
        lastPieceIndex = (int) ((selectedFileOffset + selectedFileSize - 1) / pieceLength);
        interestedPieceIndex = 0;
        int pieceCount = lastPieceIndex - firstPieceIndex + 1;
        int target = Math.max(MIN_PREPARE_COUNT, Math.min(MAX_PREPARE_COUNT, (int) (prepareSize / pieceLength)));
        piecesToPrepare = Math.min(target, Math.max(1, pieceCount / 2));
        if (restart) {
            state = State.RETRIEVING_META;
            startDownload();
        }
    }

    /**
     * Get the filenames of the files in the torrent
     *
     * @return {@link String[]}
     */
    public String[] getFileNames() {
        FileStorage fileStorage = torrentHandle.torrentFile().files();
        String[] fileNames = new String[fileStorage.numFiles()];
        for (int i = 0; i < fileStorage.numFiles(); i++) {
            fileNames[i] = fileStorage.fileName(i);
        }
        return fileNames;
    }

    /**
     * Prepare the beginning for playback. Prioritize the end for container
     * metadata without waiting for every trailing piece.
     */
    public synchronized void startDownload() {
        if (state == State.STREAMING || state == State.STARTING) return;
        state = State.STARTING;
        int pieceCount = lastPieceIndex - firstPieceIndex + 1;
        hasPieces = new boolean[pieceCount];
        urgentPieces = new boolean[pieceCount];
        priorityCursor = 0;
        PieceIndexBitfield completed = torrentHandle.status(TorrentHandle.QUERY_PIECES).pieces();
        int completedCount = completed.size();
        for (int i = 0; i < pieceCount; i++) {
            int piece = firstPieceIndex + i;
            hasPieces[i] = piece < completedCount ? completed.getBit(piece) : torrentHandle.havePiece(piece);
        }
        contiguousPieces = new ContiguousPieces(hasPieces, pieceLength, selectedFileOffset, selectedFileSize);
        lastPublishedContiguousBytes = -1;
        preparePieces = new ArrayList<>();
        TorrentInfo info = torrentHandle.torrentFile();
        bufferProgress = new BufferProgress(torrentHandle.status().blockSize());
        for (int i = 0; i < pieceCount; i++) {
            if (i < piecesToPrepare && !hasPieces[i]) {
                int piece = firstPieceIndex + i;
                preparePieces.add(piece);
                bufferProgress.addPiece(piece, info.pieceSize(piece));
                prioritizePiece(i, 1000);
            }
        }
        prioritizeFileEnd();
        lastProgressUpdateNanos = 0;
        torrentHandle.resume();
        if (listener != null) listener.onStreamStarted(this);
        if (preparePieces.isEmpty()) finishPreparation();
        else sendStreamProgress();
    }

    private void finishPreparation() {
        startSequentialMode();
        state = State.STREAMING;
        sendStreamProgress();
        if (listener != null) listener.onStreamReady(this);
    }

    /** Recover if a piece-finished alert was dropped or arrived before registration. */
    synchronized void reconcilePreparation() {
        if (closed || state != State.STARTING || preparePieces == null) return;
        try {
            boolean changed = false;
            Iterator<Integer> pending = preparePieces.iterator();
            while (pending.hasNext()) {
                int piece = pending.next();
                if (torrentHandle.havePiece(piece)) {
                    hasPieces[piece - firstPieceIndex] = true;
                    bufferProgress.pieceFinished(piece);
                    pending.remove();
                    changed = true;
                }
            }
            if (preparePieces.isEmpty()) finishPreparation();
            else if (changed) sendStreamProgress();
        } catch (RuntimeException error) {
            state = State.UNKNOWN;
            if (listener != null && !closed) listener.onStreamError(this, error);
        }
    }

    /**
     * Check if the piece that contains the specified bytes were downloaded already
     *
     * @param bytes The bytes you're interested in
     * @return {@code true} if downloaded, {@code false} if not
     */
    public synchronized boolean hasBytes(long bytes) {
        if (hasPieces == null || bytes < 0 || bytes >= getVideoSize()) return false;
        long offset = selectedFileOffset + bytes;
        int index = (int) (offset / pieceLength) - firstPieceIndex;
        if (index < 0 || index >= hasPieces.length) return false;
        if (!hasPieces[index] && !closed && torrentHandle.havePiece(index + firstPieceIndex)) {
            hasPieces[index] = true;
        }
        return hasPieces[index];
    }

    /**
     * Set the bytes of the selected file that you're interested in
     * The piece of that specific offset is selected and that piece plus the 1 preceding and the 3 after it.
     * These pieces will then be prioritised, which results in continuing the sequential download after that piece
     *
     * @param bytes The bytes you're interested in
     */
    public synchronized void setInterestedBytes(long bytes) {
        if (hasPieces == null || bytes < 0 || bytes >= getVideoSize()) return;
        if (closed) return;
        int pieceIndex = (int) ((selectedFileOffset + bytes) / pieceLength) - firstPieceIndex;
        if (pieceIndex < 0 || pieceIndex >= hasPieces.length) return;
        interestedPieceIndex = pieceIndex;
        priorityCursor = pieceIndex;
        prioritizeWindow();
    }

    /**
     * Checks if the interesting pieces are downloaded already
     *
     * @return {@code true} if the 5 pieces that were selected using `setInterestedBytes` are all reported complete including the `nextPieces`, {@code false} if not
     */
    public boolean hasInterestedBytes(int nextPieces) {
        for (int i = 0; i < 5 + nextPieces; i++) {
            int index = interestedPieceIndex + i;
            if (hasPieces.length <= index || index < 0) {
                continue;
            }

            if (!hasPieces[interestedPieceIndex + i]) {
                return false;
            }
        }
        return true;
    }

    /**
     * Checks if the interesting pieces are downloaded already
     *
     * @return {@code true} if the 5 pieces that were selected using `setInterestedBytes` are all reported complete, {@code false} if not
     */
    public boolean hasInterestedBytes() {
        return hasInterestedBytes(5);
    }

    /**
     * Get the index of the piece we're currently interested in
     * @return Interested piece index
     */
    public int getInterestedPieceIndex() {
        return interestedPieceIndex;
    }

    /**
     * Get amount of pieces to prepare
     * @return Amount of pieces to prepare
     */
    public Integer getPiecesToPrepare() {
        return piecesToPrepare;
    }

    /**
     * Start sequential mode downloading
     */
    private void startSequentialMode() {
        resetPriorities();

        if (hasPieces == null) {
            torrentHandle.setFlags(torrentHandle.getFlags().or_(TorrentFlags.SEQUENTIAL_DOWNLOAD));
        } else {
            // Priorities were reset, so start a fresh sliding window.
            Arrays.fill(urgentPieces, false);
            priorityCursor = interestedPieceIndex;
            prioritizeWindow();
            prioritizeFileEnd();
        }
    }

    private void prioritizePiece(int index, int deadlineMs) {
        if (urgentPieces[index] || hasPieces[index]) return;
        int piece = index + firstPieceIndex;
        torrentHandle.piecePriority(piece, Priority.TOP_PRIORITY);
        torrentHandle.setPieceDeadline(piece, deadlineMs);
        urgentPieces[index] = true;
    }

    private void prioritizeWindow() {
        if (urgentPieces == null) return;
        while (priorityCursor < hasPieces.length && hasPieces[priorityCursor]) priorityCursor++;
        int window = (int) Math.max(4, Math.min(24, PRIORITY_WINDOW_BYTES / pieceLength));
        int pending = 0;
        for (int i = priorityCursor; i < hasPieces.length && pending < window; i++) {
            if (!hasPieces[i]) {
                prioritizePiece(i, 1000 + pending * 200);
                pending++;
            }
        }
    }

    private void prioritizeFileEnd() {
        for (int piece = lastPieceIndex; piece >= firstPieceIndex && piece > lastPieceIndex - 2; piece--) {
            if (!hasPieces[piece - firstPieceIndex]) {
                prioritizePiece(piece - firstPieceIndex, 1000);
            }
        }
    }

    /**
     * Get current torrent state
     *
     * @return {@link State}
     */
    public State getState() {
        return state;
    }

    /**
     * Piece finished
     *
     * @param alert
     */
    private void pieceFinished(PieceFinishedAlert alert) {
        if (hasPieces == null || preparePieces == null) return;
        int index = alert.pieceIndex() - firstPieceIndex;
        if (index < 0 || index >= hasPieces.length) return;
        hasPieces[index] = true;
        if (state == State.STARTING) {
            if (preparePieces.remove(Integer.valueOf(alert.pieceIndex()))) {
                bufferProgress.pieceFinished(alert.pieceIndex());
                if (preparePieces.isEmpty()) finishPreparation();
                else sendStreamProgressIfDue();
            }
        } else if (state == State.STREAMING && index >= interestedPieceIndex) {
            prioritizeWindow();
        }
        if (state == State.STREAMING && contiguousPieces != null) {
            long bytes = contiguousPieces.bytes();
            if (bytes == selectedFileSize && lastPublishedContiguousBytes != bytes) sendStreamProgress();
            else {
                // Download progress can advance beyond a gap in the playable
                // prefix. Keep queue status current at the same bounded rate.
                sendStreamProgressIfDue();
            }
        }
    }

    private void blockFinished(BlockFinishedAlert alert) {
        if (bufferProgress == null) return;
        if (state == State.STARTING) {
            if (bufferProgress.blockFinished(alert.pieceIndex(), alert.blockIndex())) {
                sendStreamProgressIfDue();
            }
        }
    }

    private void hashFailed(HashFailedAlert alert) {
        if (state == State.STARTING && bufferProgress != null
                && preparePieces.contains(alert.pieceIndex())) {
            bufferProgress.pieceFailed(alert.pieceIndex());
            sendStreamProgress();
        }
    }

    private void sendStreamProgressIfDue() {
        if (System.nanoTime() - lastProgressUpdateNanos >= PROGRESS_UPDATE_INTERVAL_NANOS) {
            sendStreamProgress();
        }
    }

    private void sendStreamProgress() {
        if (listener == null || bufferProgress == null) return;
        TorrentStatus status = torrentHandle.status();
        float progress = status.progress() * 100;
        if (Float.isNaN(progress)) progress = 0;
        progress = Math.max(0f, Math.min(100f, progress));
        int seeds = status.numSeeds();
        int downloadSpeed = status.downloadPayloadRate();
        lastProgressUpdateNanos = System.nanoTime();
        long contiguousBytes = contiguousPieces == null ? 0 : contiguousPieces.bytes();
        lastPublishedContiguousBytes = contiguousBytes;
        listener.onStreamProgress(this, new StreamStatus(progress, bufferProgress.percent(),
                seeds, downloadSpeed, contiguousBytes, selectedFileSize));
    }

    @Override
    public int[] types() {
        return new int[]{
                AlertType.PIECE_FINISHED.swig(),
                AlertType.BLOCK_FINISHED.swig(),
                AlertType.HASH_FAILED.swig()
        };
    }

    /** Wake readers before removing the native torrent handle. */
    public void closeStreams() {
        synchronized (this) { closed = true; }
        List<TorrentInputStream> streams = activeStreams();
        for (TorrentInputStream stream : streams) {
            try { stream.close(); } catch (java.io.IOException ignored) { }
        }
    }

    private synchronized List<TorrentInputStream> activeStreams() {
        List<TorrentInputStream> streams = new ArrayList<>();
        Iterator<WeakReference<TorrentInputStream>> iterator = torrentStreamReferences.iterator();
        while (iterator.hasNext()) {
            TorrentInputStream stream = iterator.next().get();
            if (stream == null) iterator.remove();
            else streams.add(stream);
        }
        return streams;
    }

    @Override
    public void alert(Alert<?> alert) {
        synchronized (this) {
            if (closed || !(alert instanceof TorrentAlert)
                    || !torrentHandle.equals(((TorrentAlert<?>) alert).handle())) return;
            switch (alert.type()) {
                case PIECE_FINISHED:
                    pieceFinished((PieceFinishedAlert) alert);
                    break;
                case BLOCK_FINISHED:
                    blockFinished((BlockFinishedAlert) alert);
                    break;
                case HASH_FAILED:
                    hashFailed((HashFailedAlert) alert);
                    break;
                default:
                    break;
            }
        }
        // Only a verified piece can unblock a reader. Block alerts are much
        // more frequent and do not need to allocate a list of active streams.
        if (alert.type() == AlertType.PIECE_FINISHED) {
            // Readers may call hasBytes while holding the stream lock.
            for (TorrentInputStream stream : activeStreams()) stream.alert(alert);
        }
    }
}
