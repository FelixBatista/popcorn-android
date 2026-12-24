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

import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;

import org.libtorrent4j.AddTorrentParams;
import org.libtorrent4j.Vectors;
import org.libtorrent4j.swig.error_code;
import org.libtorrent4j.swig.add_torrent_params;
import org.libtorrent4j.SessionManager;
import org.libtorrent4j.SessionParams;
import org.libtorrent4j.SettingsPack;
import org.libtorrent4j.TorrentFlags;
import org.libtorrent4j.TorrentHandle;
import org.libtorrent4j.alerts.AddTorrentAlert;
import org.libtorrent4j.swig.settings_pack;
import com.github.se_bastiaan.torrentstream.exceptions.DirectoryModifyException;
import com.github.se_bastiaan.torrentstream.exceptions.NotInitializedException;
import com.github.se_bastiaan.torrentstream.exceptions.TorrentInfoException;
import com.github.se_bastiaan.torrentstream.listeners.DHTStatsAlertListener;
import com.github.se_bastiaan.torrentstream.listeners.TorrentAddedAlertListener;
import com.github.se_bastiaan.torrentstream.listeners.TorrentListener;
import com.github.se_bastiaan.torrentstream.utils.FileUtils;
import com.github.se_bastiaan.torrentstream.utils.ThreadUtils;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CopyOnWriteArrayList;

public final class TorrentStream {

    private static final String LIBTORRENT_THREAD_NAME = "TORRENTSTREAM_LIBTORRENT", STREAMING_THREAD_NAME = "TORRENTSTREAMER_STREAMING";
    private static TorrentStream sThis;

    private CountDownLatch initialisingLatch;
    private volatile SessionManager torrentSession;
    private volatile boolean initialising = false, initialised = false, isStreaming = false, isCanceled = false;
    private volatile TorrentOptions torrentOptions;

    private volatile Torrent currentTorrent;
    private String currentTorrentUrl;
    private String currentTorrentFile;
    private Integer dhtNodes = 0;

    private final CopyOnWriteArrayList<TorrentListener> listeners = new CopyOnWriteArrayList<>();

    private HandlerThread libTorrentThread, streamingThread;
    private Handler libTorrentHandler, streamingHandler, preparationHandler;

    private final Runnable preparationCheck = new Runnable() {
        @Override public void run() {
            Torrent torrent = currentTorrent;
            if (torrent == null) return;
            torrent.reconcilePreparation();
            if (currentTorrent == torrent && preparationHandler != null) {
                preparationHandler.postDelayed(this, 1500);
            }
        }
    };

    private final DHTStatsAlertListener dhtStatsAlertListener = new DHTStatsAlertListener() {
        @Override
        public void stats(int totalDhtNodes) {
            dhtNodes = totalDhtNodes;
        }
    };

    private final TorrentAddedAlertListener torrentAddedAlertListener = new TorrentAddedAlertListener() {
        @Override
        public void torrentAdded(AddTorrentAlert alert) {
            InternalTorrentListener listener = new InternalTorrentListener();
            TorrentHandle th = torrentSession.find(alert.handle().infoHash());
            currentTorrent = new Torrent(th, listener, torrentOptions.prepareSize, currentTorrentFile);

            torrentSession.addListener(currentTorrent);
            if (preparationHandler != null) {
                preparationHandler.removeCallbacks(preparationCheck);
                preparationHandler.postDelayed(preparationCheck, 1500);
            }
        }
    };

    private TorrentStream(TorrentOptions options) {
        torrentOptions = options;
        initialise();
    }

    public static TorrentStream init(TorrentOptions options) {
        sThis = new TorrentStream(options);
        return sThis;
    }

    public static TorrentStream getInstance() throws NotInitializedException {
        if (sThis == null)
            throw new NotInitializedException();

        return sThis;
    }

    /**
     * Obtain internal session manager
     * @return {@link SessionManager}
     */
    public SessionManager getSessionManager() {
        return torrentSession;
    }

    private void initialise() {
        if (libTorrentThread != null && torrentSession != null) {
            resumeSession();
        } else {
            if ((initialising || initialised) && libTorrentThread != null) {
                libTorrentThread.interrupt();
            }

            initialising = true;
            initialised = false;
            initialisingLatch = new CountDownLatch(1);

            libTorrentThread = new HandlerThread(LIBTORRENT_THREAD_NAME);
            libTorrentThread.start();
            libTorrentHandler = new Handler(libTorrentThread.getLooper());
            preparationHandler = new Handler(libTorrentThread.getLooper());
            libTorrentHandler.post(new Runnable() {
                @Override
                public void run() {
                    torrentSession = new SessionManager();
                    applyOptions(torrentOptions);

                    torrentSession.addListener(dhtStatsAlertListener);
                    torrentSession.startDht();

                    initialising = false;
                    initialised = true;
                    initialisingLatch.countDown();
                }
            });
        }
    }

    /**
     * Resume TorrentSession
     */
    public void resumeSession() {
        if (libTorrentThread != null && torrentSession != null) {
            // Preserve initialization and preparation callbacks on this handler.

            //resume torrent session if needed
            if (torrentSession.isPaused()) {
                libTorrentHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        torrentSession.resume();
                    }
                });
            }

            if (!torrentSession.isDhtRunning()) {
                libTorrentHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        torrentSession.startDht();
                    }
                });
            }
        }
    }

    /**
     * Pause TorrentSession
     */
    public void pauseSession() {
        if (!isStreaming)
            libTorrentHandler.post(new Runnable() {
                @Override
                public void run() {
                    torrentSession.pause();
                }
            });
    }

    /**
     * Get torrent metadata, either by downloading the .torrent or fetching the magnet
     *
     * @param torrentUrl {@link String} URL to .torrent or magnet link
     * @return {@link AddTorrentParams}
     */
    private AddTorrentParams getTorrentParams(String torrentUrl, File tempDirectory) throws TorrentInfoException {
        try {
            byte[] data;
            if (torrentUrl.startsWith("magnet:")) {
                // The binding takes a timeout in seconds and returns a complete .torrent.
                data = torrentSession.fetchMagnet(torrentUrl, 30, tempDirectory);
            } else if (torrentUrl.startsWith("https://") || torrentUrl.startsWith("http://")) {
                HttpURLConnection connection = (HttpURLConnection) new URL(torrentUrl).openConnection();
                connection.setConnectTimeout(15000);
                connection.setReadTimeout(30000);
                connection.setInstanceFollowRedirects(true);
                try (InputStream input = connection.getInputStream()) {
                    data = getBytesFromInputStream(input);
                } finally {
                    connection.disconnect();
                }
            } else if (torrentUrl.startsWith("file:")) {
                try (InputStream input = new FileInputStream(new File(Uri.parse(torrentUrl).getPath()))) {
                    data = getBytesFromInputStream(input);
                }
            } else {
                throw new IOException("Unsupported torrent location");
            }
            if (data == null || data.length == 0) throw new IOException("Torrent metadata unavailable");
            error_code error = new error_code();
            // libtorrent 2.1 keeps trackers, web seeds and v2 piece layers in
            // add_torrent_params, outside torrent_info. Preserve the full object.
            AddTorrentParams params = new AddTorrentParams(
                    add_torrent_params.load_torrent_buffer(Vectors.bytes2byte_vector(data), error));
            if (error.value() != 0) throw new IOException(error.message());
            return params;
        } catch (IOException | RuntimeException error) {
            throw new TorrentInfoException(error);
        }
    }

    private byte[] getBytesFromInputStream(InputStream inputStream) throws IOException {
        ByteArrayOutputStream result = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = inputStream.read(buffer)) != -1) {
            if (result.size() + count > 32 * 1024 * 1024) throw new IOException("Torrent metadata too large");
            result.write(buffer, 0, count);
        }
        return result.toByteArray();
    }

    /**
     * Start stream download for specified torrent
     *
     * @param torrentUrl {@link String} .torrent or magnet link
     */
    public void startStream(final String torrentUrl) {
        this.startStream(torrentUrl, "");
    }

    /**
     * Start stream download for specified torrent
     *
     * @param torrentUrl {@link String} .torrent or magnet link
     * @param file {@link String} file in torrent
     */
    public synchronized void startStream(final String torrentUrl, final String file) {
        if (!initialising && !initialised)
            initialise();

        if (libTorrentHandler == null || isStreaming) return;

        isCanceled = false;
        isStreaming = true;

        streamingThread = new HandlerThread(STREAMING_THREAD_NAME);
        streamingThread.start();
        streamingHandler = new Handler(streamingThread.getLooper());

        streamingHandler.post(new Runnable() {
            @Override
            public void run() {
                if (initialisingLatch != null) {
                    try {
                        initialisingLatch.await();
                    } catch (InterruptedException e) {
                        isStreaming = false;
                        return;
                    }
                }

                currentTorrentUrl = torrentUrl;
                currentTorrentFile = file;
                Log.d("Torrent", torrentUrl + " ::: " + file);

                File saveDirectory = new File(torrentOptions.saveLocation);
                if (!saveDirectory.isDirectory() && !saveDirectory.mkdirs()) {
                    for (final TorrentListener listener : listeners) {
                        ThreadUtils.runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                listener.onStreamError(null, new DirectoryModifyException());
                            }
                        });
                    }
                    isStreaming = false;
                    return;
                }

                torrentSession.removeListener(torrentAddedAlertListener);
                try {
                    AddTorrentParams params = getTorrentParams(torrentUrl, saveDirectory);
                    if (isCanceled) return;
                    params.setSavePath(saveDirectory.getAbsolutePath());
                    params.setFlags(params.getFlags().or_(TorrentFlags.SEQUENTIAL_DOWNLOAD));
                    torrentSession.addListener(torrentAddedAlertListener);
                    torrentSession.swig().async_add_torrent(params.swig());
                } catch (TorrentInfoException | RuntimeException error) {
                    isStreaming = false;
                    final TorrentInfoException failure = error instanceof TorrentInfoException
                            ? (TorrentInfoException) error : new TorrentInfoException(error);
                    for (final TorrentListener listener : new ArrayList<>(listeners)) {
                        ThreadUtils.runOnUiThread(() -> listener.onStreamError(null, failure));
                    }
                }
            }
        });
    }

    /**
     * Stop current torrent stream
     */
    public synchronized void stopStream() {
        // Keep the session initialization callback alive.

        if (preparationHandler != null)
            preparationHandler.removeCallbacks(preparationCheck);
        if (streamingHandler != null)
            streamingHandler.removeCallbacksAndMessages(null);

        isCanceled = true;
        isStreaming = false;
        if (currentTorrent != null) {
            final File saveLocation = currentTorrent.getSaveLocation();

            currentTorrent.closeStreams();
            currentTorrent.pause();
            torrentSession.removeListener(currentTorrent);
            torrentSession.remove(currentTorrent.getTorrentHandle());
            currentTorrent = null;

            if (torrentOptions.removeFiles) {
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        int tries = 0;
                        while (!FileUtils.recursiveDelete(saveLocation) && tries < 5) {
                            tries++;
                            try {
                                Thread.sleep(1000); // If deleted failed then something is still using the file, wait and then retry
                            } catch (InterruptedException e) {
                                for (final TorrentListener listener : listeners) {
                                    ThreadUtils.runOnUiThread(new Runnable() {
                                        @Override
                                        public void run() {
                                            listener.onStreamError(currentTorrent, new DirectoryModifyException());
                                        }
                                    });
                                }
                            }
                        }
                    }
                }).start();
            }
        }

        if (streamingThread != null) {
            streamingThread.quitSafely();
            streamingThread = null;
        }

        for (final TorrentListener listener : listeners) {
            ThreadUtils.runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    listener.onStreamStopped();
                }
            });
        }
    }

    public TorrentOptions getOptions() {
        return torrentOptions;
    }

    public void setOptions(TorrentOptions options) {
        torrentOptions = options;
        Handler handler = libTorrentHandler;
        if (handler != null) {
            handler.post(() -> {
                if (torrentSession != null) applyOptions(torrentOptions);
            });
        }
    }

    private void applyOptions(TorrentOptions options) {
        SettingsPack settingsPack = new SettingsPack()
            .anonymousMode(options.anonymousMode)
            .connectionsLimit(options.maxConnections)
            .downloadRateLimit(options.maxDownloadSpeed)
            .uploadRateLimit(options.maxUploadSpeed)
            .activeDhtLimit(options.maxDht);

        if (options.listeningPort != -1) {
            String ifStr = String.format(Locale.ENGLISH, "%s:%d", "0.0.0.0", options.listeningPort);
            settingsPack.setString(settings_pack.string_types.listen_interfaces.swigValue(), ifStr);
        }

        if (options.proxyHost != null) {
            settingsPack.setString(settings_pack.string_types.proxy_hostname.swigValue(), options.proxyHost);
            if (options.proxyUsername != null) {
                settingsPack.setString(settings_pack.string_types.proxy_username.swigValue(), options.proxyUsername);
                if (options.proxyPassword != null) {
                    settingsPack.setString(settings_pack.string_types.proxy_password.swigValue(), options.proxyPassword);
                }
            }
        }

        if (options.peerFingerprint != null) {
            settingsPack.setString(settings_pack.string_types.peer_fingerprint.swigValue(), options.peerFingerprint);
        }

        if (!torrentSession.isRunning()) {
            SessionParams sessionParams = new SessionParams(settingsPack);
            torrentSession.start(sessionParams);
        } else {
            torrentSession.applySettings(settingsPack);
        }
    }

    public boolean isStreaming() {
        return isStreaming;
    }

    public String getCurrentTorrentUrl() {
        return currentTorrentUrl;
    }

    public Integer getTotalDhtNodes() {
        return dhtNodes;
    }

    public Torrent getCurrentTorrent() {
        return currentTorrent;
    }

    public void addListener(TorrentListener listener) {
        if (listener != null)
            listeners.addIfAbsent(listener);
    }

    public void removeListener(TorrentListener listener) {
        if (listener != null)
            listeners.remove(listener);
    }

    protected class InternalTorrentListener implements TorrentListener {

        public void onStreamStarted(final Torrent torrent) {
            for (final TorrentListener listener : listeners) {
                ThreadUtils.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        listener.onStreamStarted(torrent);
                    }
                });
            }
        }

        public void onStreamError(final Torrent torrent, final Exception e) {
            for (final TorrentListener listener : listeners) {
                ThreadUtils.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        listener.onStreamError(torrent, e);
                    }
                });
            }
        }

        public void onStreamReady(final Torrent torrent) {
            for (final TorrentListener listener : listeners) {
                ThreadUtils.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        listener.onStreamReady(torrent);
                    }
                });
            }
        }

        public void onStreamProgress(final Torrent torrent, final StreamStatus status) {
            for (final TorrentListener listener : listeners) {
                ThreadUtils.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        listener.onStreamProgress(torrent, status);
                    }
                });
            }
        }

        @Override
        public void onStreamStopped() {
            // Not used
        }

        @Override
        public void onStreamPrepared(final Torrent torrent) {
            for (final TorrentListener listener : listeners) {
                ThreadUtils.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        listener.onStreamPrepared(torrent);
                    }
                });
            }
            if (torrentOptions.autoDownload) torrent.startDownload();
        }
    }

}
