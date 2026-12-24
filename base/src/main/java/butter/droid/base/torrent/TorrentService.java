/*
 * This file is part of Butter.
 *
 * Butter is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Butter is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with Butter. If not, see <http://www.gnu.org/licenses/>.
 */

package butter.droid.base.torrent;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.util.AtomicFile;
import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;

import com.github.se_bastiaan.torrentstream.StreamStatus;
import com.github.se_bastiaan.torrentstream.Torrent;
import com.github.se_bastiaan.torrentstream.TorrentOptions;
import com.github.se_bastiaan.torrentstreamserver.TorrentServerListener;
import com.github.se_bastiaan.torrentstreamserver.TorrentStreamNotInitializedException;
import com.github.se_bastiaan.torrentstreamserver.TorrentStreamServer;
import com.sjl.foreground.Foreground;

import org.json.JSONArray;
import org.json.JSONException;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.Reader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Timer;
import java.util.TimerTask;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

import butter.droid.base.ButterApplication;
import butter.droid.base.Constants;
import butter.droid.base.R;
import butter.droid.base.activities.TorrentActivity;
import butter.droid.base.content.preferences.Prefs;
import butter.droid.base.utils.FileUtils;
import butter.droid.base.utils.NetworkUtils;
import butter.droid.base.utils.PrefUtils;
import timber.log.Timber;

public class TorrentService extends Service implements TorrentServerListener {

    private static final Integer NOTIFICATION_ID = 3423423;
    private static final String CHANNEL_ID = "torrent_service";
    private static final String CHANNEL_NAME = "Torrent Service";
    private static final Object DOWNLOAD_STATE_LOCK = new Object();
    private static final AtomicLong DOWNLOAD_STATE_REVISION = new AtomicLong();
    private static final ExecutorService DOWNLOAD_STATE_STORAGE = Executors.newSingleThreadExecutor();

    private static TorrentService sThis;

    private TorrentStreamServer mTorrentStreamServer;
    private Torrent mCurrentTorrent;
    private String mCurrentStreamUrl;
    private StreamStatus mStreamStatus;

    private final List<DownloadItem> mDownloads = new ArrayList<>();
    private final List<DownloadListener> mDownloadListeners = new ArrayList<>();
    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private DownloadItem mActiveDownload;
    private String mManagedPlaybackId;
    private Intent mExternalPlayerIntent;
    private float mLastDownloadProgress = -1f;
    private long mLastDownloadPersistAt;
    private boolean mInForeground = false, mIsReady = false, mStopped = false;

    private IBinder mBinder = new ServiceBinder();
    private final CopyOnWriteArrayList<TorrentServerListener> mListener = new CopyOnWriteArrayList<>();

    private PowerManager.WakeLock mWakeLock;
    private Class mCurrentActivityClass;
    private Timer mUpdateTimer;
    private File mDownloadStateFile;
    private Foreground.Binding mForegroundBinding;
    private final BroadcastReceiver mNetworkReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            // Resume queued Wi-Fi-only downloads when a permitted network
            // becomes available, without turning a mobile connection into a
            // surprise download.
            startNextDownload();
        }
    };

    public interface DownloadListener {
        void onDownloadsChanged();
    }

    public class ServiceBinder extends Binder {
        public TorrentService getService() {
            return TorrentService.this;
        }
    }

    private TorrentOptions getTorrentOptions() {
        return getTorrentOptions(getDownloadDirectory());
    }

    private TorrentOptions getTorrentOptions(File downloadDirectory) {
        return new TorrentOptions.Builder()
                .saveLocation(downloadDirectory)
                .removeFilesAfterStop(false)
                .maxConnections(PrefUtils.get(this, Prefs.LIBTORRENT_CONNECTION_LIMIT, 200))
                .maxDownloadSpeed(PrefUtils.get(this, Prefs.LIBTORRENT_DOWNLOAD_LIMIT, 0))
                .maxUploadSpeed(PrefUtils.get(this, Prefs.LIBTORRENT_UPLOAD_LIMIT, 0))
                .build();
    }

    private void createChannel(NotificationManager notificationManager) {
        if (Build.VERSION.SDK_INT < 26) { return; }
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_DEFAULT);
        // channel.setDescription("Torrent service notifications.");
        notificationManager.createNotificationChannel(channel);
    } 

    @Override
    public void onCreate() {
        super.onCreate();
        ensureForeground();
        sThis = this;
        mDownloadStateFile = new File(getFilesDir(), "download-queue.json");
        loadDownloads();
        mForegroundBinding = Foreground.get().addListener(mForegroundListener);
        mTorrentStreamServer = TorrentStreamServer.getInstance();
        // Listen on all interfaces for casting, but use loopback for local
        // playback. Android can expose multiple addresses for one network.
        mTorrentStreamServer.setServerHost("0.0.0.0");
        mTorrentStreamServer.setServerPort(Constants.SERVER_PORT);
        mTorrentStreamServer.setTorrentOptions(getTorrentOptions());
        mTorrentStreamServer.startTorrentStream();
        registerReceiver(mNetworkReceiver, new IntentFilter("android.net.conn.CONNECTIVITY_CHANGE"));
        startNextDownload();

    }

    private void ensureForeground() {
        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notif_logo)
                .setContentTitle(getString(R.string.app_name) + " - " + getString(R.string.running))
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_SERVICE);
        Notification notification = builder.build();
        NotificationManager notifManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        this.createChannel(notifManager);
        startForeground(NOTIFICATION_ID, notification);
    }

    @Override
    public void onTimeout(int startId, int foregroundServiceType) {
        stopSelf();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        Timber.d("onDestroy");
        if (mActiveDownload != null && DownloadItem.DOWNLOADING.equals(mActiveDownload.getStatus())) {
            mActiveDownload.setStatus(DownloadItem.QUEUED);
            persistDownloads();
        }
        unregisterReceiver(mNetworkReceiver);
        if (mForegroundBinding != null) {
            mForegroundBinding.unbind();
            mForegroundBinding = null;
        }
        stopCurrentTorrent();
        mTorrentStreamServer.stopTorrentStream();
        if (sThis == this) {
            sThis = null;
        }
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        // Keep the foreground torrent service alive so queued downloads continue.
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Timber.d("onStartCommand");
        // A service already running can receive another foreground start.
        ensureForeground();
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        Timber.d("onBind");

        if(mInForeground) {
            stopForeground();
        }

        return mBinder;
    }

    @Override
    public void onRebind(Intent intent) {
        super.onRebind(intent);
        Timber.d("onRebind");

        if(mInForeground) {
            stopForeground();
        }
    }

    /** Stable root for persistent queue data; never use the transient torrents cache. */
    private File getDownloadDirectory() {
        return butter.droid.base.utils.StorageUtils.getDownloadDirectory(this);
    }

    /**
     * New queued downloads receive an isolated directory, so cancelling a
     * season-pack file can never recursively delete a sibling queue item.
     * Entries created before this format retain the shared root and are only
     * ever deleted as their exact selected file.
     */
    private File getDownloadDirectory(DownloadItem item) {
        File root = getDownloadDirectory();
        if (item == null) {
            return root;
        }
        String stored = item.getStorageDirectory();
        if (stored.isEmpty()) {
            String name = "queue-" + Long.toHexString(item.getCreatedAt())
                    + "-" + Integer.toHexString(item.getId().hashCode());
            File directory = new File(root, name);
            try {
                if (directory.getCanonicalFile().getParentFile().equals(root.getCanonicalFile())) {
                    item.setStorageDirectory(directory.getAbsolutePath());
                    if (!directory.isDirectory()) {
                        directory.mkdirs();
                    }
                    return directory;
                }
            } catch (IOException e) {
                Timber.e(e, "Could not prepare isolated download directory");
            }
            return root;
        }
        try {
            File directory = new File(stored).getCanonicalFile();
            if (directory.getParentFile().equals(root.getCanonicalFile())
                    && directory.getName().startsWith("queue-")) {
                if (!directory.isDirectory()) {
                    directory.mkdirs();
                }
                return directory;
            }
        } catch (IOException e) {
            Timber.e(e, "Invalid persisted download directory");
        }
        // Legacy or invalid metadata never gets recursive-delete privileges.
        return root;
    }

    private boolean isDownloadAllowedOnCurrentNetwork() {
        if (!PrefUtils.get(this, Prefs.WIFI_ONLY, true)) {
            return true;
        }
        return NetworkUtils.isWifiConnected(this) || NetworkUtils.isEthernetConnected(this);
    }

    public List<DownloadItem> getDownloads() {
        return new ArrayList<>(mDownloads);
    }

    public DownloadItem getDownload(String id) {
        for (DownloadItem item : mDownloads) {
            if (item.getId().equals(id)) {
                return item;
            }
        }
        return null;
    }

    public void addDownloadListener(DownloadListener listener) {
        if (listener != null && !mDownloadListeners.contains(listener)) {
            mDownloadListeners.add(listener);
        }
    }

    public void removeDownloadListener(DownloadListener listener) {
        mDownloadListeners.remove(listener);
    }

    public void enqueueDownload(DownloadItem item) {
        if (item == null) {
            return;
        }
        DownloadItem existing = getDownload(item.getId());
        if (existing == null) {
            mDownloads.add(item);
        } else if (DownloadItem.ERROR.equals(existing.getStatus())) {
            existing.setStatus(DownloadItem.QUEUED);
            existing.setError("");
        } else {
            notifyDownloadListeners();
            return;
        }
        persistDownloads();
        notifyDownloadListeners();
        startNextDownload();
    }

    public void pauseDownload(String id) {
        DownloadItem item = getDownload(id);
        if (item == null) {
            return;
        }
        if (DownloadItem.QUEUED.equals(item.getStatus())) {
            item.setStatus(DownloadItem.PAUSED);
            persistDownloads();
            notifyDownloadListeners();
            return;
        }
        if (!DownloadItem.DOWNLOADING.equals(item.getStatus())) {
            return;
        }

        boolean active = mActiveDownload == item;
        item.setStatus(DownloadItem.PAUSED);
        if (active) {
            // The torrent engine owns only one active download. Release that
            // slot so another queued item can run; the persistent torrent
            // options keep the partial files for a later resume.
            mActiveDownload = null;
            mManagedPlaybackId = null;
            stopCurrentTorrent();
        }
        persistDownloads();
        notifyDownloadListeners();
        if (active) {
            startNextDownload();
        }
    }

    public void resumeDownload(String id) {
        DownloadItem item = getDownload(id);
        if (item == null || (!DownloadItem.PAUSED.equals(item.getStatus())
                && !DownloadItem.ERROR.equals(item.getStatus()))) {
            return;
        }
        item.setStatus(DownloadItem.QUEUED);
        item.setError("");
        persistDownloads();
        notifyDownloadListeners();
        if (mActiveDownload == item && mCurrentTorrent != null) {
            item.setStatus(DownloadItem.DOWNLOADING);
            mCurrentTorrent.resume();
            persistDownloads();
            notifyDownloadListeners();
        } else {
            // If another item is active this remains queued and starts when
            // the current download releases the single torrent slot.
            startNextDownload();
        }
    }

    public void cancelDownload(String id) {
        DownloadItem item = getDownload(id);
        if (item == null) {
            return;
        }
        boolean active = item == mActiveDownload;
        if (active) {
            mManagedPlaybackId = null;
            mActiveDownload = null;
            stopCurrentTorrent();
        }
        mDownloads.remove(item);
        deleteDownloadFiles(item);
        persistDownloads();
        notifyDownloadListeners();
        if (active) {
            startNextDownload();
        }
    }

    /** Delete only this queue item's isolated directory or exact selected file. */
    private void deleteDownloadFiles(DownloadItem item) {
        if (item == null) {
            return;
        }
        try {
            File root = getDownloadDirectory().getCanonicalFile();
            String stored = item.getStorageDirectory();
            if (!stored.isEmpty()) {
                File directory = new File(stored).getCanonicalFile();
                if (directory.getParentFile().equals(root) && directory.getName().startsWith("queue-")) {
                    FileUtils.recursiveDelete(directory);
                    return;
                }
            }
            if (item.getFilePath().isEmpty()) {
                return;
            }
            File video = new File(item.getFilePath()).getCanonicalFile();
            if (!video.getParentFile().equals(root) && !video.getPath().startsWith(root.getPath() + File.separator)) {
                Timber.w("Refusing to delete download outside managed storage: " + video);
                return;
            }
            // A legacy download may share a torrent directory with siblings;
            // never recursively remove its parent.
            if (video.isFile() && !video.delete()) {
                Timber.w("Could not delete selected download file: " + video);
            }
        } catch (IOException e) {
            Timber.e(e, "Could not remove download files");
        }
    }

    /** Returns true when the URL/file is owned by the persistent download queue. */
    public boolean isManagedDownload(String torrentUrl, String torrentFile) {
        for (DownloadItem item : mDownloads) {
            if (item.getTorrentUrl().equals(torrentUrl) && item.getTorrentFile().equals(torrentFile)) {
                return true;
            }
        }
        return false;
    }

    public boolean isManagedPlayback(String torrentUrl, String torrentFile) {
        if (mManagedPlaybackId == null) {
            return false;
        }
        DownloadItem item = getDownload(mManagedPlaybackId);
        return item != null && item.getTorrentUrl().equals(torrentUrl)
                && item.getTorrentFile().equals(torrentFile);
    }

    /** Claims an active queued torrent for playback without starting a second torrent. */
    public boolean claimDownloadForPlayback(String id) {
        DownloadItem item = getDownload(id);
        if (item == null) {
            return false;
        }
        if (DownloadItem.COMPLETED.equals(item.getStatus()) && item.isFinishedFileAvailable()) {
            return true;
        }
        if (DownloadItem.PAUSED.equals(item.getStatus())) {
            resumeDownload(id);
        } else {
            startNextDownload();
        }
        if (item == mActiveDownload) {
            mManagedPlaybackId = id;
            return true;
        }
        return false;
    }

    public void releaseManagedPlayback(String id) {
        if (!id.equals(mManagedPlaybackId)) {
            return;
        }
        mManagedPlaybackId = null;
        if (mActiveDownload != null && id.equals(mActiveDownload.getId())
                && DownloadItem.COMPLETED.equals(mActiveDownload.getStatus())) {
            mActiveDownload = null;
            stopCurrentTorrent();
            startNextDownload();
        }
    }

    public void releaseManagedPlayback(String torrentUrl, String torrentFile) {
        for (DownloadItem item : mDownloads) {
            if (item.getTorrentUrl().equals(torrentUrl) && item.getTorrentFile().equals(torrentFile)) {
                releaseManagedPlayback(item.getId());
                return;
            }
        }
    }

    private void startNextDownload() {
        if (mActiveDownload != null || mTorrentStreamServer == null || mTorrentStreamServer.isStreaming()
                || !isDownloadAllowedOnCurrentNetwork()) {
            return;
        }
        for (DownloadItem item : mDownloads) {
            if (!DownloadItem.QUEUED.equals(item.getStatus())) {
                continue;
            }
            getDownloadDirectory(item);
            mActiveDownload = item;
            mLastDownloadProgress = -1f;
            mLastDownloadPersistAt = 0L;
            item.setStatus(DownloadItem.DOWNLOADING);
            item.setError("");
            persistDownloads();
            notifyDownloadListeners();
            streamTorrent(item.getTorrentUrl(), item.getTorrentFile());
            // A completed queue item clears the prior foreground state. Make
            // the replacement item foreground immediately if the app is
            // already backgrounded so Android does not kill the queue.
            if (Foreground.get().isBackground()) {
                mInForeground = true;
                showDownloadNotification();
            }
            return;
        }
    }

    private void loadDownloads() {
        if (mDownloadStateFile == null || !mDownloadStateFile.isFile()) {
            return;
        }
        StringBuilder contents = new StringBuilder();
        try {
            Reader reader = new InputStreamReader(new FileInputStream(mDownloadStateFile), "UTF-8");
            char[] buffer = new char[4096];
            int count;
            while ((count = reader.read(buffer)) != -1) {
                contents.append(buffer, 0, count);
            }
            reader.close();
            JSONArray array = new JSONArray(contents.toString());
            for (int i = 0; i < array.length(); i++) {
                DownloadItem item = DownloadItem.fromJson(array.getJSONObject(i));
                if (DownloadItem.DOWNLOADING.equals(item.getStatus())) {
                    item.setStatus(DownloadItem.QUEUED);
                } else if (DownloadItem.COMPLETED.equals(item.getStatus())
                        && !item.isFinishedFileAvailable()) {
                    item.setStatus(DownloadItem.ERROR);
                    item.setError(getString(R.string.download_file_missing));
                }
                mDownloads.add(item);
            }
        } catch (Exception e) {
            Timber.e("Could not load download queue", e);
        }
    }

    private void persistDownloads() {
        persistDownloads(false);
    }

    private void persistDownloads(boolean asynchronous) {
        if (mDownloadStateFile == null) {
            return;
        }
        JSONArray array = new JSONArray();
        for (DownloadItem item : mDownloads) {
            array.put(item.toJson());
        }
        File destination = mDownloadStateFile;
        byte[] data = array.toString().getBytes(StandardCharsets.UTF_8);
        long revision = DOWNLOAD_STATE_REVISION.incrementAndGet();
        if (asynchronous) {
            DOWNLOAD_STATE_STORAGE.execute(() -> writeDownloadState(destination, data, revision));
        } else {
            writeDownloadState(destination, data, revision);
        }
    }

    private static void writeDownloadState(File destination, byte[] data, long revision) {
        synchronized (DOWNLOAD_STATE_LOCK) {
            if (revision != DOWNLOAD_STATE_REVISION.get()) return;
            AtomicFile stateFile = new AtomicFile(destination);
            FileOutputStream output = null;
            try {
                output = stateFile.startWrite();
                output.write(data);
                output.flush();
                stateFile.finishWrite(output);
            } catch (IOException e) {
                if (output != null) {
                    stateFile.failWrite(output);
                }
                Timber.e("Could not save download queue", e);
            }
        }
    }

    private void notifyDownloadListeners() {
        for (final DownloadListener listener : new ArrayList<>(mDownloadListeners)) {
            mMainHandler.post(new Runnable() {
                @Override
                public void run() {
                    listener.onDownloadsChanged();
                }
            });
        }
    }

    public void setCurrentActivity(TorrentActivity activity) {
        mCurrentActivityClass = activity.getClass();

        if(mInForeground) {
            stopForeground();
            showDownloadNotification();
        }
    }

    /** Keep the external player as the notification's resume destination. */
    public void setExternalPlayerIntent(Intent intent) {
        mExternalPlayerIntent = intent == null ? null : new Intent(intent);
        if (mInForeground) {
            showDownloadNotification();
        }
    }

    public void clearExternalPlayerIntent() {
        setExternalPlayerIntent(null);
    }

    public void showDownloadNotification() {
        if (Foreground.get().isForeground()) return;

        Intent notificationIntent;
        if (mExternalPlayerIntent != null) {
            notificationIntent = new Intent(mExternalPlayerIntent);
            notificationIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        } else if (mCurrentActivityClass != null) {
            notificationIntent = new Intent(this, mCurrentActivityClass);
            notificationIntent.setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        } else {
            notificationIntent = getPackageManager().getLaunchIntentForPackage(getPackageName());
            if (notificationIntent == null) {
                return;
            }
            notificationIntent.setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        }
        PendingIntent pendingIntent = PendingIntent.getActivity(this, 0, notificationIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent stopIntent = new Intent(this, TorrentBroadcastReceiver.class);
        stopIntent.setAction(TorrentBroadcastReceiver.STOP);
        PendingIntent pendingStopIntent = PendingIntent.getBroadcast(this, TorrentBroadcastReceiver.REQUEST_CODE, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        NotificationCompat.Action stopAction = new NotificationCompat.Action.Builder(R.drawable.abc_ic_clear_material, getString(R.string.stop), pendingStopIntent).build();

        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notif_logo)
                .setContentTitle(getString(R.string.app_name) + " - " + getString(R.string.running))
                .setContentText(getString(R.string.tap_to_resume))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(pendingIntent)
                .addAction(stopAction)
                .setCategory(NotificationCompat.CATEGORY_SERVICE);

        if (mExternalPlayerIntent != null) {
            builder.setContentText(getString(R.string.tap_to_resume));
            builder.addAction(new NotificationCompat.Action.Builder(
                    android.R.drawable.ic_media_play, getString(R.string.resume), pendingIntent).build());
        } else if (mStreamStatus != null && mIsReady) {
            String downloadSpeed;
            DecimalFormat df = new DecimalFormat("#############0.00");
            if (mStreamStatus.downloadSpeed / 1024 < 1000) {
                downloadSpeed = df.format(mStreamStatus.downloadSpeed / 1024) + " KB/s";
            } else {
                downloadSpeed = df.format(mStreamStatus.downloadSpeed / (1024 * 1024)) + " MB/s";
            }
            String progress = df.format(mStreamStatus.progress);
            builder.setContentText(progress + "%, ↓" + downloadSpeed);
        }

        Notification notification = builder.build();

        NotificationManager notifManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);

        notifManager.notify(NOTIFICATION_ID, notification);
        startForeground(NOTIFICATION_ID, notification);

        if(mUpdateTimer == null) {
            mUpdateTimer = new Timer();
            mUpdateTimer.scheduleAtFixedRate(new UpdateTask(), 5000, 5000);
        }
    }

    private void stopForeground() {
        // Do not let the periodic notification task recreate a stale
        // "downloading" notification after the torrent has completed.
        mInForeground = false;
        mStreamStatus = null;
        stopForeground(true);
        if(mUpdateTimer != null) {
            mUpdateTimer.cancel();
            mUpdateTimer.purge();
            mUpdateTimer = null;
        }
    }

    public void streamTorrent(@NonNull final String torrentUrl, @NonNull final String torrentFile) {
        Timber.d("streamTorrent");
        mStopped = false;

        if (mTorrentStreamServer.isStreaming()) return;

        Timber.d("Starting streaming");

        PowerManager powerManager = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if(mWakeLock != null && mWakeLock.isHeld()) {
            mWakeLock.release();
            mWakeLock = null;
        }
        String WAKE_LOCK = "PCT:TorrentService_WakeLock";
        mWakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK);
        mWakeLock.acquire();

        TorrentOptions options = mActiveDownload == null
                ? getTorrentOptions() : getTorrentOptions(getDownloadDirectory(mActiveDownload));
        if (mActiveDownload == null) {
            options = new TorrentOptions.Builder()
                    .saveLocation(ButterApplication.getStreamDir())
                    .removeFilesAfterStop(true)
                    .maxConnections(PrefUtils.get(this, Prefs.LIBTORRENT_CONNECTION_LIMIT, 200))
                    .maxDownloadSpeed(PrefUtils.get(this, Prefs.LIBTORRENT_DOWNLOAD_LIMIT, 0))
                    .maxUploadSpeed(PrefUtils.get(this, Prefs.LIBTORRENT_UPLOAD_LIMIT, 0))
                    .build();
        }
        // TorrentStream retains options across streams. Always replace them
        // so a queue item never inherits the ephemeral cache/delete policy.
        mTorrentStreamServer.setTorrentOptions(options);

        mIsReady = false;
        mTorrentStreamServer.addListener(this);
        try {
            mTorrentStreamServer.startStream(torrentUrl, torrentFile);
        } catch (Exception e) {
            Timber.e("Torrent Error occurred", e);
            if (mActiveDownload != null) {
                mActiveDownload.setStatus(DownloadItem.ERROR);
                mActiveDownload.setError(e.getMessage() == null ? getString(R.string.unknown_error) : e.getMessage());
                mActiveDownload = null;
                persistDownloads();
                notifyDownloadListeners();
            }
            stopCurrentTorrent();
            startNextDownload();
        }
    }

    private void stopCurrentTorrent() {
        mStopped = true;
        mTorrentStreamServer.removeListener(this);

        if (mWakeLock != null && mWakeLock.isHeld()) {
            mWakeLock.release();
            mWakeLock = null;
        }

        if (mInForeground || mUpdateTimer != null) {
            stopForeground();
        }
        // Stop even during asynchronous metadata startup. TorrentStreamServer
        // owns the web server separately from its isStreaming state.
        mTorrentStreamServer.stopStream();
        mIsReady = false;
        mCurrentTorrent = null;
        mCurrentStreamUrl = null;
        mStreamStatus = null;
        mExternalPlayerIntent = null;
    }

    public void stopStreaming() {
        // A managed download belongs to the queue and must not be stopped by
        // a detail/player screen losing focus.
        if (mActiveDownload != null) {
            return;
        }
        stopCurrentTorrent();
        Timber.d("Stopped ephemeral torrent stream");
    }

    public void stopEphemeralStreaming() {
        stopStreaming();
    }

    public boolean isStreaming() {
        return mTorrentStreamServer.isStreaming();
    }

    public boolean isReady() {
        return mIsReady;
    }

    public boolean checkStopped() {
        if(mStopped) {
            mStopped = false;
            return true;
        }
        return false;
    }

    public void addListener(@NonNull TorrentServerListener listener) {
        mListener.addIfAbsent(listener);
    }

    public void removeListener(@NonNull TorrentServerListener listener) {
        mListener.remove(listener);
    }

    public static void bindHere(Context context, ServiceConnection serviceConnection) {
        // Start only from a user-visible playback activity.
        start(context);
        Intent torrentServiceIntent = new Intent(context, TorrentService.class);
        context.bindService(torrentServiceIntent, serviceConnection, Context.BIND_AUTO_CREATE);
    }

    public static void start(Context context) {
        Intent torrentServiceIntent = new Intent(context, TorrentService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(torrentServiceIntent);
        } else {
            context.startService(torrentServiceIntent);
        }
    }

    static void stop() {
        if (sThis == null) {
            return;
        }
        if (sThis.mActiveDownload != null) {
            sThis.cancelDownload(sThis.mActiveDownload.getId());
        } else {
            sThis.stopStreaming();
        }
    }

    private Foreground.Listener mForegroundListener = new Foreground.Listener() {
        @Override
        public void onBecameForeground() {
            if (!mTorrentStreamServer.isStreaming()) {
                mTorrentStreamServer.resumeSession();
            } else {
                mInForeground = false;
                stopForeground();
            }
        }

        @Override
        public void onBecameBackground() {
            if (!mTorrentStreamServer.isStreaming()) {
                mTorrentStreamServer.pauseSession();
            } else {
                mInForeground = true;
                showDownloadNotification();
            }
        }
    };

    public Torrent getCurrentTorrent() {
        return mCurrentTorrent;
    }

    public String getCurrentTorrentUrl() {
        return mTorrentStreamServer.getCurrentTorrentUrl();
    }

    public String getCurrentStreamUrl() {
        return mCurrentStreamUrl;
    }

    @Override
    public void onStreamPrepared(Torrent torrent) {
        if (butter.droid.base.BuildConfig.DEBUG && torrent != null) {
            mMainHandler.postDelayed(() -> {
                try {
                    org.libtorrent4j.TorrentHandle handle = torrent.getTorrentHandle();
                    org.libtorrent4j.TorrentStatus status = handle.status();
                    Timber.d("Torrent state=%s peers=%d trackers=%d error=%s announcing=%s",
                            status.state(), status.numPeers(), handle.trackers().size(),
                            status.errorCode().isError(), status.announcingToTrackers());
                } catch (RuntimeException error) {
                    Timber.d(error, "Torrent status unavailable");
                }
            }, 5000);
        }
        mCurrentTorrent = torrent;
        if (mActiveDownload != null && torrent != null) {
            mActiveDownload.setFilePath(torrent.getVideoFile().getAbsolutePath());
            persistDownloads();
            notifyDownloadListeners();
            if (DownloadItem.PAUSED.equals(mActiveDownload.getStatus())) {
                torrent.pause();
            }
        }

        for(TorrentServerListener listener : mListener) {
            listener.onStreamPrepared(torrent);
        }
    }

    @Override
    public void onStreamStarted(Torrent torrent) {
        for(TorrentServerListener listener : mListener) {
            listener.onStreamStarted(torrent);
        }
    }

    @Override
    public void onStreamError(Torrent torrent, Exception e) {
        Timber.e("Torrent error", e);
        if (mActiveDownload != null) {
            mActiveDownload.setStatus(DownloadItem.ERROR);
            mActiveDownload.setError(e == null || e.getMessage() == null
                    ? getString(R.string.unknown_error) : e.getMessage());
            persistDownloads();
            notifyDownloadListeners();
            mActiveDownload = null;
            stopCurrentTorrent();
            startNextDownload();
        } else {
            // Ordinary streams also own a wake lock and web server. Errors
            // must release both instead of leaving a hidden active service.
            stopCurrentTorrent();
        }
        for(TorrentServerListener listener : new ArrayList<>(mListener)) {
            listener.onStreamError(torrent, e);
        }
    }

    @Override
    public void onStreamReady(Torrent torrent) {
        mCurrentTorrent = torrent;

        for(TorrentServerListener listener : mListener) {
            listener.onStreamReady(torrent);
        }
    }

    @Override
    public void onStreamProgress(Torrent torrent, StreamStatus streamStatus) {
        boolean completedDownload = false;
        if (mActiveDownload != null && streamStatus != null) {
            DownloadItem activeDownload = mActiveDownload;
            activeDownload.setProgress(streamStatus.progress);
            activeDownload.setSeeds(streamStatus.seeds);
            activeDownload.setSpeed(streamStatus.downloadSpeed);
            if (torrent != null && activeDownload.getFilePath().isEmpty()) {
                activeDownload.setFilePath(torrent.getVideoFile().getAbsolutePath());
            }
            boolean completed = torrent != null
                    && torrent.getTorrentHandle().status().isFinished()
                    && !DownloadItem.COMPLETED.equals(activeDownload.getStatus());
            completedDownload = completed;
            long now = System.currentTimeMillis();
            boolean changed = completed || mLastDownloadProgress < 0f
                    || Math.abs(streamStatus.progress - mLastDownloadProgress) >= 0.25f
                    || now - mLastDownloadPersistAt >= 2000L;
            if (completed) {
                activeDownload.setProgress(100f);
                activeDownload.setStatus(DownloadItem.COMPLETED);
            }
            if (changed) {
                mLastDownloadProgress = streamStatus.progress;
                mLastDownloadPersistAt = now;
                // AtomicFile.finishWrite can sync to disk. Keep routine progress
                // writes off the UI thread, and commit completion immediately.
                persistDownloads(!completed);
                notifyDownloadListeners();
            }
            if (completed && mManagedPlaybackId == null) {
                mActiveDownload = null;
                // Clear the notification state before stopping the torrent;
                // onStreamStopped can otherwise race the timer with the old
                // progress value and recreate a completed download notice.
                mStreamStatus = null;
                stopCurrentTorrent();
                startNextDownload();
            }
        }
        for(TorrentServerListener listener : mListener) {
            if (null != listener) {
                listener.onStreamProgress(torrent, streamStatus);
            }
        }

        if(mInForeground && !completedDownload) {
            mStreamStatus = streamStatus;
        }
    }

    @Override
    public void onStreamStopped() {
        for(TorrentServerListener listener : mListener) {
            if (listener != null) {
                listener.onStreamStopped();
            }
        }
        if (mActiveDownload == null) {
            startNextDownload();
        }
    }

    @Override
    public void onServerReady(String url) {
        mIsReady = true;
        mCurrentStreamUrl = url;

        for(TorrentServerListener listener : mListener) {
            if (listener != null) {
                listener.onServerReady(url);
            }
        }
    }

    private class UpdateTask extends TimerTask {
        @Override
        public void run() {
            if(mInForeground) {
                showDownloadNotification();
            } else {
                stopForeground();
            }
        }
    }

}
