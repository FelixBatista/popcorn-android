package com.github.se_bastiaan.torrentstream;

import org.libtorrent4j.AlertListener;
import org.libtorrent4j.alerts.Alert;
import org.libtorrent4j.alerts.AlertType;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;

class TorrentInputStream extends FilterInputStream implements AlertListener {
    private Torrent torrent;
    private boolean stopped;
    private long location;
    private final long fileSize;
    private long verifiedStart = -1;
    private long verifiedEnd = -1;

    TorrentInputStream(Torrent torrent, InputStream inputStream) {
        super(inputStream);

        this.torrent = torrent;
        this.fileSize = torrent.getVideoSize();
    }

    private synchronized boolean waitForPiece(long offset) {
        if (offset >= verifiedStart && offset < verifiedEnd) return true;
        while (!Thread.currentThread().isInterrupted() && !stopped) {
            try {
                if (torrent.hasBytes(offset)) {
                    verifiedStart = offset;
                    verifiedEnd = torrent.getPieceEnd(offset);
                    return true;
                }

                // Recheck the native piece state even if an alert was missed.
                wait(1000);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        }

        return false;
    }

    @Override
    public synchronized int read() throws IOException {
        byte[] single = new byte[1];
        return read(single, 0, 1) < 0 ? -1 : single[0] & 0xff;
    }

    @Override
    public synchronized int read(byte[] buffer, int offset, int length) throws IOException {
        if (buffer == null) throw new NullPointerException("buffer");
        if (offset < 0 || length < 0 || offset > buffer.length - length) throw new IndexOutOfBoundsException();
        if (length == 0) return 0;
        long remaining = fileSize - location;
        if (remaining <= 0 || stopped) return -1;
        if (!waitForPiece(location)) return -1;
        // Never block a readable portion on the next, still missing piece.
        int count = (int) Math.min(Math.min(length, remaining), verifiedEnd - location);

        // A piece-finished alert may arrive before the disk write is visible.
        for (int retry = 0; retry < 250 && !stopped; retry++) {
            int read = super.read(buffer, offset, count);
            if (read >= 0) {
                location += read;
                return read;
            }
            try {
                wait(20);
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                return -1;
            }
        }
        if (stopped) return -1;
        throw new IOException("Torrent data was not written to disk");
    }

    @Override
    public void close() throws IOException {
        synchronized (this) {
            stopped = true;
            notifyAll();
        }

        super.close();
    }

    @Override
    public synchronized long skip(long n) throws IOException {
        long requested = Math.max(0, Math.min(n, fileSize - location));
        long skipped = super.skip(requested);
        location += skipped;
        return skipped;
    }

    @Override
    public boolean markSupported() {
        return false;
    }

    private synchronized void pieceFinished() {
        notifyAll();
    }

    @Override
    public int[] types() {
        return new int[]{
                AlertType.PIECE_FINISHED.swig(),
        };
    }

    @Override
    public void alert(Alert<?> alert) {
        switch (alert.type()) {
            case PIECE_FINISHED:
                pieceFinished();
                break;
            default:
                break;
        }
    }
}
