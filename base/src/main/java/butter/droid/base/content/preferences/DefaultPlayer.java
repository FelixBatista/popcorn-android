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

package butter.droid.base.content.preferences;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.hardware.display.DisplayManager;
import android.net.Uri;
import android.os.Build;
import android.text.TextUtils;
import android.view.Display;

import com.github.se_bastiaan.torrentstreamserver.TorrentStreamServer;

import java.io.File;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import butter.droid.base.ButterApplication;
import butter.droid.base.providers.media.models.Episode;
import butter.droid.base.providers.media.models.Media;
import butter.droid.base.providers.subs.SubsProvider;
import butter.droid.base.torrent.StreamInfo;
import butter.droid.base.utils.LocaleUtils;
import butter.droid.base.utils.PlaybackResumeStore;
import butter.droid.base.utils.PrefUtils;

public class DefaultPlayer {

    private static final String DELIMITER = "/-/";
    private static final String VLC_PACKAGE = "org.videolan.vlc";

    /**
     * Get all available video player applications
     *
     * @return Map with options
     */
    static Map<String, String> getVideoPlayerApps() {
        Intent playerIntent = new Intent(Intent.ACTION_VIEW);
        playerIntent.setDataAndType(Uri.parse("file:///path/video.mp4"), "video/*");

        PackageManager packageManager = ButterApplication.getAppContext().getPackageManager();
        List<ResolveInfo> resolveInfoList = packageManager.queryIntentActivities(playerIntent, 0);

        HashMap<String, String> returnMap = new HashMap<>();
        for (ResolveInfo resolveInfo : resolveInfoList) {
            returnMap.put(resolveInfo.activityInfo.name + DELIMITER + resolveInfo.activityInfo.packageName, resolveInfo.activityInfo.applicationInfo.loadLabel(packageManager).toString());
        }

        playerIntent = new Intent(Intent.ACTION_VIEW, Uri.parse("/path/video.mp4"));
        playerIntent.setDataAndType(Uri.parse("/path/video.mp4"), "video/mp4");

        resolveInfoList = packageManager.queryIntentActivities(playerIntent, 0);

        for (ResolveInfo resolveInfo : resolveInfoList) {
            returnMap.put(resolveInfo.activityInfo.name + DELIMITER + resolveInfo.activityInfo.packageName, resolveInfo.activityInfo.applicationInfo.loadLabel(packageManager).toString());
        }

        return returnMap;
    }

    /**
     * Set default player
     *
     * @param playerName Name of video player
     * @param playerData Data of videoplayer (format: activity name + DELIMITER + package name)
     */
    public static void set(String playerName, String playerData) {
        if (playerName.isEmpty() || playerData.isEmpty()) {
            PrefUtils.remove(ButterApplication.getAppContext(), Prefs.DEFAULT_PLAYER);
            PrefUtils.remove(ButterApplication.getAppContext(), Prefs.DEFAULT_PLAYER_NAME);
            return;
        }

        PrefUtils.save(ButterApplication.getAppContext(), Prefs.DEFAULT_PLAYER_NAME, playerName);
        PrefUtils.save(ButterApplication.getAppContext(), Prefs.DEFAULT_PLAYER, playerData);
    }

    /**
     * Whether an active secondary display is available for PopcornTV's
     * Presentation-based player. Xiaomi USB-C HDMI paths can expose a usable
     * display without adding it to DISPLAY_CATEGORY_PRESENTATION, so inspect
     * all live displays rather than relying on that category alone.
     */
    public static boolean hasExternalDisplay(Context context) {
        if (context == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.JELLY_BEAN_MR1) {
            return false;
        }
        DisplayManager displayManager = (DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE);
        if (displayManager == null) {
            return false;
        }
        for (Display display : displayManager.getDisplays()) {
            if (display.getDisplayId() == Display.DEFAULT_DISPLAY) {
                continue;
            }
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.KITKAT_WATCH
                    || display.getState() != Display.STATE_OFF) {
                return true;
            }
        }
        return false;
    }

    /**
     * Start the standalone VLC Android app when it is installed.
     *
     * The torrent service exposes the selected file through its local HTTP server,
     * so VLC can consume the same URL without copying the stream into a second app.
     *
     * @return {@code true} if VLC was started, otherwise {@code false}
     */
    public static boolean startVlc(Media media, String subLanguage, String location) {
        return start(createVlcIntent(new StreamInfo(media, null, media == null ? "" : "resume", "", subLanguage, "", location), location));
    }

    /** Build a VLC intent while retaining the original torrent identity for resume tracking. */
    public static Intent createVlcIntent(StreamInfo info, String location) {
        if (TextUtils.isEmpty(location)) {
            return null;
        }
        Context context = ButterApplication.getAppContext();
        Media media = info == null ? null : info.getMedia();
        String subLanguage = info == null ? null : info.getSubtitleLanguage();
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setPackage(VLC_PACKAGE);
        intent.setDataAndType(Uri.parse(location), "video/*");
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);

        if (media != null) {
            String title;
            if (media.isMovie) {
                title = media.title;
            } else if (media instanceof Episode) {
                Episode episode = (Episode) media;
                title = String.format(LocaleUtils.getCurrent(), "%s S%dE%d - %s",
                        episode.showName, episode.season, episode.episode, episode.title);
            } else {
                title = media.title;
            }
            if (!TextUtils.isEmpty(title)) {
                intent.putExtra("title", title);
                intent.putExtra("filename", title);
            }
        }

        if (media != null && media.subtitles != null && media.subtitles.size() > 0
                && subLanguage != null && !subLanguage.equals("no-subs")) {
            File subsLocation = new File(SubsProvider.getStorageLocation(context),
                    media.videoId + "-" + subLanguage + ".srt");
            TorrentStreamServer.getInstance().setStreamSrtSubtitle(subsLocation);
            int extension = location.lastIndexOf('.');
            if (extension > 0) {
                intent.putExtra("subs", new Uri[]{Uri.parse(location.substring(0, extension) + ".srt")});
                intent.putExtra("subs.name", new String[]{LocaleUtils.toLocale(subLanguage).getDisplayLanguage()});
            }
        }
        addResumeExtras(intent, info, location);
        return intent;
    }

    /**
     * Build the configured external-player intent without starting it. The
     * same intent is used by the torrent notification so VLC remains
     * reachable after the user presses Home.
     */
    public static Intent createIntent(Media media, String subLanguage, String location) {
        StreamInfo info = new StreamInfo(media, null, media == null ? "" : "resume", "",
                subLanguage, "", location);
        return createIntent(info, location);
    }

    /**
     * Build the configured-player intent while retaining the original stream
     * identity. This is essential for episode/download resume state and for
     * FileProvider-backed completed files.
     */
    public static Intent createIntent(StreamInfo info, String location) {
        if (TextUtils.isEmpty(location)) {
            return null;
        }
        Context context = ButterApplication.getAppContext();
        String[] playerData = PrefUtils.get(context, Prefs.DEFAULT_PLAYER, "").split(DELIMITER);
        if (playerData.length <= 1) {
            return null;
        }

        Media media = info == null ? null : info.getMedia();
        String subLanguage = info == null ? null : info.getSubtitleLanguage();
        Intent intent = new Intent();
        if (media != null && media.subtitles != null && media.subtitles.size() > 0
                && subLanguage != null && !subLanguage.equals("no-subs")) {
            File subsLocation = new File(SubsProvider.getStorageLocation(context),
                    media.videoId + "-" + subLanguage + ".srt");
            TorrentStreamServer.getInstance().setStreamSrtSubtitle(subsLocation);
            int extension = location.lastIndexOf('.');
            if (extension > 0) {
                intent.putExtra("subs", new Uri[]{Uri.parse(location.substring(0, extension) + ".srt")});
                intent.putExtra("subs.name", new String[]{LocaleUtils.toLocale(subLanguage).getDisplayLanguage()});
            }
        }

        intent.setClassName(playerData[1], playerData[0]);
        intent.setAction(Intent.ACTION_VIEW);
        intent.setDataAndType(Uri.parse(location), "video/*");
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);

        if (media != null) {
            String title = media.title;
            if (!media.isMovie && media instanceof Episode) {
                Episode episode = (Episode) media;
                title = String.format(LocaleUtils.getCurrent(), "%s S%dE%d - %s",
                        episode.showName, episode.season, episode.episode, episode.title);
            }
            if (!TextUtils.isEmpty(title)) {
                intent.putExtra("title", title);
                intent.putExtra("filename", title);
            }
        }

        addResumeExtras(intent, info, location);
        return intent;
    }

    /**
     * Start default video player if set, otherwise return {@code false} so that the application can handle the video itself
     *
     * @param location Video location
     * @return {@code true} if activity started, {@code false} otherwise
     */
    public static boolean start(Media media, String subLanguage, String location) {
        return start(createIntent(media, subLanguage, location));
    }

    private static void addResumeExtras(Intent intent, Media media, String subLanguage, String location) {
        addResumeExtras(intent, new StreamInfo(media, null, media == null ? "" : "resume", "", subLanguage, "", location), location);
    }

    private static void addResumeExtras(Intent intent, StreamInfo info, String location) {
        Context context = ButterApplication.getAppContext();
        StreamInfo resumeInfo = info == null
                ? new StreamInfo(null, null, "", "", null, "", location)
                : new StreamInfo(info.getMedia(), null, info.getTorrentUrl(), info.getTorrentFile(),
                info.getSubtitleLanguage(), info.getQuality(), location);
        long position = PlaybackResumeStore.get(context, resumeInfo);
        // VLC understands these extras and can restore a saved millisecond
        // offset when PopcornTV already knows one. Otherwise leave normal VLC
        // history/resume behavior enabled.
        intent.putExtra("from_start", false);
        if (position > 0L) {
            intent.putExtra("position", position);
        }
    }

    /** Start a previously built external-player intent. */
    public static boolean start(Intent intent) {
        if (intent == null) {
            return false;
        }
        try {
            ButterApplication.getAppContext().startActivity(intent);
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            return false;
        }
    }

}
