// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.utils

import android.content.Context
import android.content.SharedPreferences
import android.os.Parcel
import android.util.Base64
import butter.droid.base.torrent.StreamInfo
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.security.MessageDigest
import java.security.NoSuchAlgorithmException

/** Persistent, per-media playback positions and bounded Continue Watching history. */
object PlaybackResumeStore {
    private const val PREFERENCES = "playback_resume_positions"
    private const val POSITION_PREFIX = "position_"
    private const val RECENT_ENTRIES = "recent_entries"
    private const val RECENT_KEY = "key"
    private const val RECENT_POSITION = "position"
    private const val RECENT_UPDATED = "updated"
    private const val RECENT_INFO = "info"
    private const val MAX_RECENT_ENTRIES = 50
    private val lock = Any()

    data class RecentEntry(val info: StreamInfo, val position: Long, val lastUpdated: Long)

    @JvmStatic fun get(context: Context?, info: StreamInfo?): Long {
        if (context == null || info == null) return 0L
        return LibraryStore.position(context, info)
    }

    internal fun legacyPosition(context: Context, info: StreamInfo): Long =
        preferences(context).getLong(preferenceKey(info), 0L)

    @JvmStatic fun save(context: Context?, info: StreamInfo?, position: Long) {
        if (context == null || info == null) return
        if (position <= 0L) {
            clear(context, info)
            return
        }
        val token = LibraryStore.beginSession(context, info)
        LibraryStore.saveProgress(context, info, token, position, null)
    }

    @JvmStatic fun clear(context: Context?, info: StreamInfo?) {
        if (context == null || info == null) return
        LibraryStore.removeFromContinue(context, info, restart = true)
    }

    @JvmStatic fun getRecentEntries(context: Context?): List<RecentEntry> {
        if (context == null) return emptyList()
        return LibraryStore.entries(context).mapNotNull { entry ->
            val info = entry.info ?: return@mapNotNull null
            if (!entry.record.continueWatching || entry.record.deleted) return@mapNotNull null
            RecentEntry(info, entry.record.positionMs, entry.record.updatedAt)
        }
    }

    internal fun legacyRecentEntries(context: Context?): List<RecentEntry> {
        if (context == null) return emptyList()
        return synchronized(lock) {
            val preferences = preferences(context)
            val entries = readRecents(preferences)
            val result = mutableListOf<RecentEntry>()
            for (index in 0 until entries.length()) {
                val entry = entries.optJSONObject(index) ?: continue
                val key = entry.optString(RECENT_KEY, "")
                val position = preferences.getLong(key, entry.optLong(RECENT_POSITION, 0L))
                val info = decodeStreamInfo(entry.optString(RECENT_INFO, ""))
                if (position > 0L && info != null && isRecentEligible(info)) {
                    result.add(RecentEntry(info, position, entry.optLong(RECENT_UPDATED, 0L)))
                }
            }
            result.sortedByDescending { it.lastUpdated }
        }
    }

    private fun preferences(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    private fun updateRecents(preferences: SharedPreferences, info: StreamInfo, position: Long): String {
        val key = preferenceKey(info)
        val existing = readRecents(preferences)
        val updated = JSONArray()
        try {
            updated.put(JSONObject().apply {
                put(RECENT_KEY, key)
                put(RECENT_POSITION, position)
                put(RECENT_UPDATED, System.currentTimeMillis())
                put(RECENT_INFO, encodeStreamInfo(info))
            })
            for (index in 0 until existing.length()) {
                if (updated.length() >= MAX_RECENT_ENTRIES) break
                val entry = existing.optJSONObject(index) ?: continue
                if (key != entry.optString(RECENT_KEY, "")) updated.put(JSONObject(entry.toString()))
            }
        } catch (_: JSONException) {
            // Keep the readable entries if a legacy snapshot is malformed.
        }
        return updated.toString()
    }

    private fun removeRecent(preferences: SharedPreferences, key: String): String {
        val existing = readRecents(preferences)
        val updated = JSONArray()
        for (index in 0 until existing.length()) {
            val entry = existing.optJSONObject(index) ?: continue
            if (key != entry.optString(RECENT_KEY, "")) updated.put(entry)
        }
        return updated.toString()
    }

    private fun readRecents(preferences: SharedPreferences): JSONArray = try {
        JSONArray(preferences.getString(RECENT_ENTRIES, "[]") ?: "[]")
    } catch (_: JSONException) {
        JSONArray()
    }

    internal fun isRecentEligible(info: StreamInfo): Boolean {
        if (info.getMedia() == null) return false
        if (!info.getTorrentUrl().isNullOrEmpty()) return true
        val location = info.getVideoLocation().orEmpty()
        return location.startsWith("file://") || location.startsWith("/") || location.startsWith("content://")
    }

    private fun encodeStreamInfo(info: StreamInfo): String {
        val parcel = Parcel.obtain()
        return try {
            info.writeToParcel(parcel, 0)
            Base64.encodeToString(parcel.marshall(), Base64.NO_WRAP)
        } finally {
            parcel.recycle()
        }
    }

    private fun decodeStreamInfo(encoded: String): StreamInfo? {
        if (encoded.isEmpty()) return null
        val parcel = Parcel.obtain()
        return try {
            val bytes = Base64.decode(encoded, Base64.NO_WRAP)
            parcel.unmarshall(bytes, 0, bytes.size)
            parcel.setDataPosition(0)
            StreamInfo.CREATOR.createFromParcel(parcel)
        } catch (_: RuntimeException) {
            null
        } finally {
            parcel.recycle()
        }
    }

    private fun preferenceKey(info: StreamInfo) = POSITION_PREFIX + sha256(identity(info))

    private fun identity(info: StreamInfo): String {
        val torrent = info.getTorrentUrl()
        val location = info.getVideoLocation()
        if (torrent.isNullOrEmpty() && !location.isNullOrEmpty()) return "location:$location"
        val mediaId = info.getMedia()?.videoId
        if (!mediaId.isNullOrEmpty()) return "media:$mediaId"
        if (!torrent.isNullOrEmpty()) return "torrent:$torrent|${info.getTorrentFile().orEmpty()}"
        return "title:${info.getTitle().orEmpty()}"
    }

    private fun sha256(value: String): String = try {
        val bytes = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        val hex = "0123456789abcdef"
        buildString(bytes.size * 2) {
            for (byte in bytes) {
                val unsigned = byte.toInt() and 0xff
                append(hex[unsigned ushr 4])
                append(hex[unsigned and 15])
            }
        }
    } catch (_: NoSuchAlgorithmException) {
        Integer.toHexString(value.hashCode())
    }
}
