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

package butter.droid.base.manager.updater;

import android.annotation.TargetApi;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.Observable;
import java.util.zip.CRC32;
import java.util.zip.Checksum;

import javax.inject.Inject;
import javax.inject.Singleton;

import butter.droid.base.BuildConfig;
import butter.droid.base.Constants;
import butter.droid.base.content.preferences.Prefs;
import butter.droid.base.utils.NetworkUtils;
import butter.droid.base.utils.PrefUtils;
import butter.droid.base.utils.VersionUtils;
import okio.BufferedSink;
import okio.Okio;
import timber.log.Timber;

@Singleton
public class ButterUpdateManager extends Observable {

    public static int NOTIFICATION_ID = 0x808C049;
    public final String STATUS_NO_UPDATE = "no_updates";
    public final String STATUS_GOT_UPDATE = "got_update";

    private final long MINUTES = 60 * 1000;
    private final long HOURS = 60 * MINUTES;
    private final long DAYS = 24 * HOURS;
    private final long WAKEUP_INTERVAL = 15 * MINUTES;
    private long UPDATE_INTERVAL = 3 * HOURS;

    public static final String ANDROID_PACKAGE = "application/vnd.android.package-archive";
    private final String DATA_URLS[] = BuildConfig.UPDATE_URLS;
    private Integer mCurrentUrl = 0;

    public static final String LAST_UPDATE_CHECK = "update_check";
    private static final String LAST_UPDATE_KEY = "last_update";
    public static final String UPDATE_FILE = "update_file";
    private static final String SHA1_TIME = "sha1_update_time";
    private static final String SHA1_KEY = "sha1_update";

    private final OkHttpClient mHttpClient;
    private final ObjectMapper mapper;
    private final Handler mUpdateHandler = new Handler();

    private Context mContext = null;
    private long lastUpdate = 0;
    private String mPackageName;
    private Integer mVersionCode;
    private String mVariantStr;
    private String mChannelStr;
    private String mAbi;

    private Listener mListener;
    Callback mCallback = new Callback() {
        @Override
        public void onFailure(Call call, IOException e) {
            if (mCurrentUrl < DATA_URLS.length - 1) {
                mCurrentUrl++;
                Request newRequest = new Request.Builder()
                        .url(DATA_URLS[mCurrentUrl])
                        .build();

                mHttpClient.newCall(newRequest).enqueue(mCallback);
            } else {
                setChanged();
                notifyObservers(STATUS_NO_UPDATE);
            }
        }

        @Override
        public void onResponse(Call call, Response response) throws IOException {
            String status = STATUS_NO_UPDATE;
            try {
                if (!response.isSuccessful() || response.body() == null) {
                    return;
                }
                JsonNode data = mapper.readTree(response.body().string());
                JsonNode variant = data == null ? null : data.get(mVariantStr);
                JsonNode channel = variant == null ? null : variant.get(mChannelStr);
                JsonNode arch = channel == null ? null : channel.get(mAbi);
                if (arch == null) {
                    return;
                }

                int remoteVersion = arch.path("versionCode").asInt(-1);
                String expectedChecksum = arch.path("checksum").asText("");
                String updateUrl = arch.path("updateUrl").asText("");
                int currentVersion = mVersionCode == null ? -1 : mVersionCode;
                boolean correctBuild = VersionUtils.isUsingCorrectBuild();
                boolean newer = remoteVersion > currentVersion;
                boolean correctVariantReplacement = !correctBuild && remoteVersion >= currentVersion;
                if ((newer || correctVariantReplacement)
                        && isTrustedUpdateUrl(updateUrl)
                        && isSupportedChecksum(expectedChecksum)) {
                    status = STATUS_GOT_UPDATE;
                    downloadFile(updateUrl, expectedChecksum);
                } else if (remoteVersion > 0 && (newer || correctVariantReplacement)) {
                    Timber.w("Ignoring update without HTTPS URL or supported checksum");
                }
            } catch (Exception e) {
                Timber.e(e, "Could not process update metadata");
            } finally {
                response.close();
                setChanged();
                notifyObservers(status);
            }
        }
    };
    private Runnable periodicUpdate = new Runnable() {
        @Override
        public void run() {
            checkUpdates(false);
            mUpdateHandler.removeCallbacks(periodicUpdate);
            mUpdateHandler.postDelayed(this, WAKEUP_INTERVAL);
        }
    };
    private BroadcastReceiver mConnectivityReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {

            // do application-specific task(s) based on the current network state, such
            // as enabling queuing of HTTP requests when currentNetworkInfo is connected etc.
            if (NetworkUtils.isWifiConnected(context)) {
                checkUpdates(false);
                mUpdateHandler.postDelayed(periodicUpdate, UPDATE_INTERVAL);
            } else {
                mUpdateHandler.removeCallbacks(periodicUpdate);    // no network anyway
            }
        }
    };

    @Inject
    public ButterUpdateManager(Context context, OkHttpClient okHttpClient, ObjectMapper objectMapper) {
        if (Constants.DEBUG_ENABLED) {
            UPDATE_INTERVAL = 3 * HOURS;
        } else {
            UPDATE_INTERVAL = 2 * DAYS;
        }

        mContext = context;
        mHttpClient = okHttpClient;
        mapper = objectMapper;
        mPackageName = context.getPackageName();

        try {
            PackageInfo pInfo = context.getPackageManager().getPackageInfo(mPackageName, 0);
            mVersionCode = pInfo.versionCode;
        } catch (PackageManager.NameNotFoundException e) {
            e.printStackTrace();
        }

        lastUpdate = PrefUtils.get(mContext, LAST_UPDATE_KEY, 0l);
        NOTIFICATION_ID += crc32(mPackageName);

        ApplicationInfo appinfo = context.getApplicationInfo();

        if (new File(appinfo.sourceDir).lastModified() > PrefUtils.get(mContext, SHA1_TIME, 0l)) {
            PrefUtils.save(mContext, SHA1_KEY, SHA1(appinfo.sourceDir));
            PrefUtils.save(mContext, SHA1_TIME, System.currentTimeMillis());

            String updateFile = PrefUtils.get(mContext, UPDATE_FILE, "");
            if (updateFile.length() > 0) {
                if (new File(updateFile).delete()) {
                    PrefUtils.remove(mContext, UPDATE_FILE);
                }
            }
        }

        context.registerReceiver(mConnectivityReceiver, new IntentFilter(ConnectivityManager.CONNECTIVITY_ACTION));
    }

    public void setListener(Listener listener) {
        mListener = listener;
    }

    private void downloadFile(final String location, final String expectedChecksum) {
        Request request = new Request.Builder().url(location).build();
        mHttpClient.newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                Timber.e(e, "Failed to download update file");
            }

            @Override
            public void onResponse(Call call, Response response) throws IOException {
                File partial = null;
                try {
                    if (!response.isSuccessful() || response.body() == null) {
                        return;
                    }
                    File updateDirectory = mContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
                    if (updateDirectory == null
                            || (!updateDirectory.isDirectory() && !updateDirectory.mkdirs())) {
                        Timber.e("Could not create private update directory");
                        return;
                    }
                    File downloadedFile = new File(updateDirectory, "popcorntime-update.apk");
                    partial = new File(updateDirectory, "popcorntime-update.apk.partial");
                    BufferedSink sink = Okio.buffer(Okio.sink(partial));
                    try {
                        sink.writeAll(response.body().source());
                    } finally {
                        sink.close();
                    }
                    if (!matchesChecksum(partial, expectedChecksum)) {
                        Timber.e("Downloaded update checksum did not match metadata");
                        partial.delete();
                        return;
                    }
                    if (downloadedFile.exists() && !downloadedFile.delete()) {
                        Timber.e("Could not replace previous update file");
                        return;
                    }
                    if (!partial.renameTo(downloadedFile)) {
                        Timber.e("Could not finalize verified update file");
                        return;
                    }

                    String updateFilePath = downloadedFile.getAbsolutePath();
                    PrefUtils.getPrefs(mContext).edit()
                            .putString(SHA1_KEY, SHA1(updateFilePath))
                            .putString(UPDATE_FILE, updateFilePath)
                            .putLong(SHA1_TIME, System.currentTimeMillis())
                            .apply();
                    if (mListener != null) {
                        mListener.updateAvailable(updateFilePath);
                    }
                } catch (Exception e) {
                    if (partial != null) {
                        partial.delete();
                    }
                    Timber.e(e, "Could not store verified update file");
                } finally {
                    response.close();
                }
            }
        });
    }

    public void checkUpdatesManually() {
        checkUpdates(true);
    }

    @TargetApi(Build.VERSION_CODES.LOLLIPOP)
    public void checkUpdates(boolean forced) {
        long now = System.currentTimeMillis();

        if ((!PrefUtils.get(mContext, Prefs.AUTOMATIC_UPDATES, true) || (PrefUtils.get(mContext, Prefs.WIFI_ONLY, true) && !NetworkUtils.isWifiConnected(mContext))) && !forced) {
            return;
        }

        PrefUtils.save(mContext, LAST_UPDATE_CHECK, now);

        if (forced || (lastUpdate + UPDATE_INTERVAL) < now) {
            if (DATA_URLS == null || DATA_URLS.length == 0) {
                return;
            }
            mCurrentUrl = 0;
            lastUpdate = System.currentTimeMillis();
            PrefUtils.save(mContext, LAST_UPDATE_KEY, lastUpdate);

            if (!forced && BuildConfig.GIT_BRANCH.contains("local")) return;

            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
                mAbi = Build.CPU_ABI.toLowerCase(Locale.US);
            } else {
                mAbi = Build.SUPPORTED_ABIS[0].toLowerCase(Locale.US);
            }

            if (mPackageName.contains("tv")) {
                mVariantStr = "tv";
            } else {
                mVariantStr = "mobile";
            }

            if (BuildConfig.RELEASE_TYPE.toLowerCase(Locale.US).contains("release")) {
                mChannelStr = "release";
            } else {
                mChannelStr = BuildConfig.GIT_BRANCH;
            }

            Request request = new Request.Builder()
                    .url(DATA_URLS[mCurrentUrl])
                    .build();

            mHttpClient.newCall(request).enqueue(mCallback);
        } else if(PrefUtils.contains(mContext, UPDATE_FILE)) {
            String fileName = PrefUtils.get(mContext, UPDATE_FILE, "");
            if (fileName.length() > 0) {
                if (!new File(fileName).exists()) {
                    PrefUtils.remove(mContext, UPDATE_FILE);
                } else {
                    if(mListener != null)
                        mListener.updateAvailable(fileName);
                }
            }
        }
    }

    private boolean isTrustedUpdateUrl(String location) {
        return location != null && location.startsWith("https://");
    }

    private boolean isSupportedChecksum(String checksum) {
        return checksum != null && (checksum.matches("(?i)[0-9a-f]{40}")
                || checksum.matches("(?i)[0-9a-f]{64}"));
    }

    private boolean matchesChecksum(File file, String expectedChecksum) {
        if (!isSupportedChecksum(expectedChecksum)) {
            return false;
        }
        String algorithm = expectedChecksum.length() == 64 ? "SHA-256" : "SHA-1";
        String actual = digest(file.getAbsolutePath(), algorithm);
        return expectedChecksum.equalsIgnoreCase(actual);
    }

    private String SHA1(String filename) {
        return digest(filename, "SHA-1");
    }

    private String digest(String filename, String algorithm) {
        final int BUFFER_SIZE = 8192;
        byte[] buf = new byte[BUFFER_SIZE];
        int length;
        BufferedInputStream bis = null;
        try {
            bis = new BufferedInputStream(new FileInputStream(filename));
            MessageDigest md = MessageDigest.getInstance(algorithm);
            while ((length = bis.read(buf)) != -1) {
                md.update(buf, 0, length);
            }

            byte[] array = md.digest();
            StringBuilder sb = new StringBuilder();
            for (byte anArray : array) {
                sb.append(Integer.toHexString((anArray & 0xFF) | 0x100).substring(1, 3));
            }
            return sb.toString();
        } catch (Exception e) {
            Timber.e(e, "Could not calculate update digest");
        } finally {
            if (bis != null) {
                try {
                    bis.close();
                } catch (IOException ignored) {
                    // A failed close cannot change the calculated digest.
                }
            }
        }

        return "sha1bad";
    }

    private static int crc32(String str) {
        byte bytes[] = str.getBytes();
        Checksum checksum = new CRC32();
        checksum.update(bytes, 0, bytes.length);
        return (int) checksum.getValue();
    }

    public interface Listener {
        void updateAvailable(String fileName);
    }

}
