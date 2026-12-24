/*
 * This file is part of Butter.
 *
 * Butter is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package butter.droid.base.utils;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Parcel;
import android.text.TextUtils;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.Charset;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

import butter.droid.base.providers.media.models.Media;
import butter.droid.base.torrent.StreamInfo;

/** Persistent, per-media playback positions shared by all player entry points. */
public final class PlaybackResumeStore {
    private static final String PREFERENCES = "playback_resume_positions";
    private static final String POSITION_PREFIX = "position_";
    private static final String RECENT_ENTRIES = "recent_entries";
    private static final String RECENT_KEY = "key";
    private static final String RECENT_POSITION = "position";
    private static final String RECENT_UPDATED = "updated";
    private static final String RECENT_INFO = "info";
    private static final int MAX_RECENT_ENTRIES = 50;
    private static final Charset UTF_8 = Charset.forName("UTF-8");

    private PlaybackResumeStore() { }

    public static long get(Context context, StreamInfo info) {
        if (context == null || info == null) {
            return 0L;
        }
        return preferences(context).getLong(preferenceKey(info), 0L);
    }

    /**
     * Save an unfinished position and a bounded, parcelled snapshot for the
     * Continue Watching tab. Direct trailer URLs are deliberately excluded:
     * they share media objects but are not the movie or episode itself.
     */
    public static void save(Context context, StreamInfo info, long position) {
        if (context == null || info == null) {
            return;
        }
        if (position <= 0L) {
            clear(context, info);
            return;
        }

        synchronized (PlaybackResumeStore.class) {
            SharedPreferences preferences = preferences(context);
            SharedPreferences.Editor editor = preferences.edit()
                    .putLong(preferenceKey(info), position);
            if (isRecentEligible(info)) {
                editor.putString(RECENT_ENTRIES, updateRecents(preferences, info, position));
            }
            editor.apply();
        }
    }

    public static void clear(Context context, StreamInfo info) {
        if (context == null || info == null) {
            return;
        }
        synchronized (PlaybackResumeStore.class) {
            SharedPreferences preferences = preferences(context);
            preferences.edit()
                    .remove(preferenceKey(info))
                    .putString(RECENT_ENTRIES, removeRecent(preferences, preferenceKey(info)))
                    .apply();
        }
    }

    /** Return unfinished playable items newest first for the Recent tab. */
    public static List<RecentEntry> getRecentEntries(Context context) {
        if (context == null) {
            return Collections.emptyList();
        }
        synchronized (PlaybackResumeStore.class) {
            SharedPreferences preferences = preferences(context);
            JSONArray entries = readRecents(preferences);
            ArrayList<RecentEntry> result = new ArrayList<>();
            for (int i = 0; i < entries.length(); i++) {
                JSONObject entry = entries.optJSONObject(i);
                if (entry == null) {
                    continue;
                }
                String key = entry.optString(RECENT_KEY, "");
                long position = preferences.getLong(key, entry.optLong(RECENT_POSITION, 0L));
                StreamInfo info = decodeStreamInfo(entry.optString(RECENT_INFO, ""));
                if (position > 0L && info != null && isRecentEligible(info)) {
                    result.add(new RecentEntry(info, position, entry.optLong(RECENT_UPDATED, 0L)));
                }
            }
            Collections.sort(result, new Comparator<RecentEntry>() {
                @Override
                public int compare(RecentEntry first, RecentEntry second) {
                    return Long.compare(second.getLastUpdated(), first.getLastUpdated());
                }
            });
            return result;
        }
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
    }

    private static String updateRecents(SharedPreferences preferences, StreamInfo info, long position) {
        String key = preferenceKey(info);
        JSONArray existing = readRecents(preferences);
        JSONArray updated = new JSONArray();
        try {
            JSONObject current = new JSONObject();
            current.put(RECENT_KEY, key);
            current.put(RECENT_POSITION, position);
            current.put(RECENT_UPDATED, System.currentTimeMillis());
            current.put(RECENT_INFO, encodeStreamInfo(info));
            updated.put(current);

            for (int i = 0; i < existing.length() && updated.length() < MAX_RECENT_ENTRIES; i++) {
                JSONObject entry = existing.optJSONObject(i);
                if (entry == null || key.equals(entry.optString(RECENT_KEY, ""))) {
                    continue;
                }
                updated.put(new JSONObject(entry.toString()));
            }
        } catch (JSONException ignored) {
            // A malformed snapshot should never prevent playback-position persistence.
        }
        return updated.toString();
    }

    private static String removeRecent(SharedPreferences preferences, String key) {
        JSONArray existing = readRecents(preferences);
        JSONArray updated = new JSONArray();
        for (int i = 0; i < existing.length(); i++) {
            JSONObject entry = existing.optJSONObject(i);
            if (entry != null && !key.equals(entry.optString(RECENT_KEY, ""))) {
                updated.put(entry);
            }
        }
        return updated.toString();
    }

    private static JSONArray readRecents(SharedPreferences preferences) {
        String serialized = preferences.getString(RECENT_ENTRIES, "[]");
        try {
            return new JSONArray(serialized);
        } catch (JSONException ignored) {
            return new JSONArray();
        }
    }

    private static boolean isRecentEligible(StreamInfo info) {
        if (info.getMedia() == null) {
            return false;
        }
        if (!TextUtils.isEmpty(info.getTorrentUrl())) {
            return true;
        }
        String location = info.getVideoLocation();
        return !TextUtils.isEmpty(location)
                && (location.startsWith("file://") || location.startsWith("/")
                || location.startsWith("content://"));
    }

    private static String encodeStreamInfo(StreamInfo info) {
        Parcel parcel = Parcel.obtain();
        try {
            info.writeToParcel(parcel, 0);
            return Base64.encodeToString(parcel.marshall(), Base64.NO_WRAP);
        } finally {
            parcel.recycle();
        }
    }

    private static StreamInfo decodeStreamInfo(String encoded) {
        if (TextUtils.isEmpty(encoded)) {
            return null;
        }
        Parcel parcel = Parcel.obtain();
        try {
            byte[] bytes = Base64.decode(encoded, Base64.NO_WRAP);
            parcel.unmarshall(bytes, 0, bytes.length);
            parcel.setDataPosition(0);
            return StreamInfo.CREATOR.createFromParcel(parcel);
        } catch (IllegalArgumentException ignored) {
            return null;
        } finally {
            parcel.recycle();
        }
    }

    public static final class RecentEntry {
        private final StreamInfo info;
        private final long position;
        private final long lastUpdated;

        private RecentEntry(StreamInfo info, long position, long lastUpdated) {
            this.info = info;
            this.position = position;
            this.lastUpdated = lastUpdated;
        }

        public StreamInfo getInfo() {
            return info;
        }

        public long getPosition() {
            return position;
        }

        public long getLastUpdated() {
            return lastUpdated;
        }
    }

    private static String preferenceKey(StreamInfo info) {
        String identity = identity(info);
        return POSITION_PREFIX + sha256(identity);
    }

    /**
     * Prefer the catalog identity so a downloaded file and a streamed quality
     * of the same movie/episode share a position. Direct links and torrent-only
     * entries fall back to their stable source identity.
     */
    private static String identity(StreamInfo info) {
        // A direct URL (such as a trailer) can reuse a Movie object. Keep it
        // separate from the movie's torrent/download resume record.
        if (TextUtils.isEmpty(info.getTorrentUrl()) && !TextUtils.isEmpty(info.getVideoLocation())) {
            return "location:" + info.getVideoLocation();
        }

        Media media = info.getMedia();
        if (media != null && !TextUtils.isEmpty(media.videoId)) {
            return "media:" + media.videoId;
        }

        if (!TextUtils.isEmpty(info.getTorrentUrl())) {
            return "torrent:" + info.getTorrentUrl() + "|" + nullToEmpty(info.getTorrentFile());
        }

        return "title:" + nullToEmpty(info.getTitle());
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(value.getBytes(UTF_8));
            final char[] hex = "0123456789abcdef".toCharArray();
            StringBuilder result = new StringBuilder(bytes.length * 2);
            for (byte valueByte : bytes) {
                int unsigned = valueByte & 0xff;
                result.append(hex[unsigned >>> 4]).append(hex[unsigned & 15]);
            }
            return result.toString();
        } catch (NoSuchAlgorithmException e) {
            // SHA-256 is required by Android; this fallback keeps the key
            // deterministic on an unusual runtime without exposing a URL as
            // a SharedPreferences key.
            return Integer.toHexString(value.hashCode());
        }
    }
}
