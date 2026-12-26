// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.utils

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.app.UiModeManager
import android.content.res.Configuration
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Parcel
import butter.droid.base.providers.media.models.Episode
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.providers.media.models.Show
import butter.droid.base.torrent.StreamInfo
import butter.droid.base.torrent.TorrentService
import org.json.JSONObject
import org.popcorntime.shared.LibraryKey
import org.popcorntime.shared.LibraryKind
import org.popcorntime.shared.LibraryProfile
import org.popcorntime.shared.LibraryRecord
import org.popcorntime.shared.LibrarySyncPolicy
import org.popcorntime.shared.ProfilePolicy
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Local, transactional library. Playback tokens prevent late callbacks from restoring removed entries. */
object LibraryStore {
    const val DEFAULT_PROFILE = "default"
    private const val DATABASE = "streaming-library.db"
    private const val VERSION = 1
    private const val PREFS = "streaming-library"
    private var helper: Helper? = null
    private var migrated = false

    data class Entry(
        val record: LibraryRecord,
        val info: StreamInfo?,
        val watchedAt: Long = 0,
        val sessionId: String? = null,
    )

    private class Helper(context: Context) : SQLiteOpenHelper(context, DATABASE, null, VERSION) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE profiles (id TEXT PRIMARY KEY, name TEXT NOT NULL, child INTEGER NOT NULL, max_rating INTEGER)")
            db.execSQL("INSERT INTO profiles VALUES ('default', 'Default', 0, NULL)")
            db.execSQL("""CREATE TABLE entries (
                profile TEXT NOT NULL, id TEXT NOT NULL, key_json TEXT NOT NULL, title TEXT NOT NULL,
                rating INTEGER, info BLOB, position INTEGER NOT NULL DEFAULT 0, duration INTEGER,
                completed INTEGER NOT NULL DEFAULT 0, continuing INTEGER NOT NULL DEFAULT 0,
                favorite INTEGER NOT NULL DEFAULT 0, later INTEGER NOT NULL DEFAULT 0,
                watched INTEGER NOT NULL DEFAULT 0, deleted INTEGER NOT NULL DEFAULT 0,
                updated INTEGER NOT NULL DEFAULT 0, session TEXT, PRIMARY KEY(profile, id))""")
            db.execSQL("CREATE INDEX entries_recent ON entries(profile, continuing, updated)")
            db.execSQL("CREATE TABLE collections (profile TEXT NOT NULL, name TEXT NOT NULL, PRIMARY KEY(profile, name))")
            db.execSQL("CREATE TABLE members (profile TEXT NOT NULL, collection TEXT NOT NULL, id TEXT NOT NULL, PRIMARY KEY(profile, collection, id))")
            db.execSQL("CREATE TABLE migrations (id TEXT PRIMARY KEY)")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            error("Missing library migration from $oldVersion to $newVersion")
        }
    }

    @Synchronized private fun database(context: Context): SQLiteDatabase {
        val app = context.applicationContext
        val db = (helper ?: Helper(app).also { helper = it }).writableDatabase
        if (!migrated) {
            db.beginTransaction()
            try {
                if (!hasMigration(db, "legacy-recents")) {
                    for (entry in PlaybackResumeStore.legacyRecentEntries(app)) {
                        val key = key(entry.info)
                        ensureEntry(db, DEFAULT_PROFILE, key, entry.info)
                        val values = ContentValues().apply {
                            put("position", entry.position)
                            put("continuing", 1)
                            put("watched", entry.lastUpdated)
                            put("updated", entry.lastUpdated)
                        }
                        db.update("entries", values, "profile=? AND id=? AND updated=0",
                            arrayOf(DEFAULT_PROFILE, key.storageId))
                    }
                    db.execSQL("INSERT OR IGNORE INTO migrations VALUES ('legacy-recents')")
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            migrated = true
        }
        return db
    }

    private fun hasMigration(db: SQLiteDatabase, id: String): Boolean =
        db.rawQuery("SELECT 1 FROM migrations WHERE id=?", arrayOf(id)).use { it.moveToFirst() }

    fun key(info: StreamInfo): LibraryKey {
        val media = info.getMedia()
        val location = info.getVideoLocation()
        if (info.getTorrentUrl().isNullOrEmpty() && !location.isNullOrEmpty()) {
            return LibraryKey("local", LibraryKind.LOCAL, location)
        }
        val id = media?.videoId?.takeIf { it.isNotBlank() } ?: media?.imdbId?.takeIf { it.isNotBlank() }
        if (media is Episode) {
            val episodeId = id ?: "${media.season}:${media.episode}"
            val seriesId = media.imdbId?.takeIf { it.isNotBlank() && it != episodeId }
                ?: episodeId.substringBefore(':').takeIf { it != episodeId }
                ?: info.getShowTitle().orEmpty().ifBlank { episodeId }
            return LibraryKey("catalog:${media.getProviderType()}", LibraryKind.EPISODE, seriesId, episodeId)
        }
        if (id != null && media != null) {
            val kind = if (media is Show) LibraryKind.SERIES else LibraryKind.MOVIE
            return LibraryKey("catalog:${media.getProviderType()}", kind, id)
        }
        val local = info.getVideoLocation() ?: info.getTorrentUrl() ?: info.getTitle().orEmpty()
        return LibraryKey("local", LibraryKind.LOCAL, local)
    }

    fun key(media: Media): LibraryKey = key(StreamInfo(media, null, null, null))

    private fun encodeKey(key: LibraryKey) = JSONObject().apply {
        put("provider", key.provider)
        put("kind", key.kind.name)
        put("title", key.titleId)
        put("episode", key.episodeId)
        put("edition", key.editionId)
    }.toString()

    private fun decodeKey(json: String): LibraryKey? = runCatching {
        val obj = JSONObject(json)
        LibraryKey(obj.getString("provider"), LibraryKind.valueOf(obj.getString("kind")),
            obj.getString("title"), obj.optString("episode").takeIf { it.isNotEmpty() },
            obj.optString("edition").takeIf { it.isNotEmpty() })
    }.getOrNull()

    private fun encodeInfo(info: StreamInfo): ByteArray {
        val parcel = Parcel.obtain()
        return try {
            info.writeToParcel(parcel, 0)
            parcel.marshall()
        } finally {
            parcel.recycle()
        }
    }

    private fun decodeInfo(bytes: ByteArray?): StreamInfo? {
        if (bytes == null) return null
        val parcel = Parcel.obtain()
        return try {
            parcel.unmarshall(bytes, 0, bytes.size)
            parcel.setDataPosition(0)
            StreamInfo.CREATOR.createFromParcel(parcel)
        } catch (_: RuntimeException) {
            null
        } finally {
            parcel.recycle()
        }
    }

    private fun ensureEntry(db: SQLiteDatabase, profile: String, key: LibraryKey, info: StreamInfo?, rating: Int? = info?.getMedia()?.let(::rating)) {
        val values = ContentValues().apply {
            put("profile", profile)
            put("id", key.storageId)
            put("key_json", encodeKey(key))
            put("title", info?.getTitle().orEmpty())
            put("rating", rating)
            if (info != null) put("info", encodeInfo(info))
        }
        db.insertWithOnConflict("entries", null, values, SQLiteDatabase.CONFLICT_IGNORE)
    }

    private fun nextUpdated(db: SQLiteDatabase, profile: String, key: LibraryKey): Long {
        val previous = db.rawQuery("SELECT updated FROM entries WHERE profile=? AND id=?",
            arrayOf(profile, key.storageId)).use { if (it.moveToFirst()) it.getLong(0) else 0L }
        return maxOf(System.currentTimeMillis(), if (previous < Long.MAX_VALUE) previous + 1 else previous)
    }

    fun activeProfileId(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("active", DEFAULT_PROFILE) ?: DEFAULT_PROFILE

    fun activeProfile(context: Context): LibraryProfile =
        profile(context, activeProfileId(context)) ?: LibraryProfile(DEFAULT_PROFILE, "Default")

    fun profile(context: Context, id: String): LibraryProfile? =
        database(context).rawQuery("SELECT id,name,child,max_rating FROM profiles WHERE id=?", arrayOf(id)).use {
            if (!it.moveToFirst()) null else LibraryProfile(it.getString(0), it.getString(1), it.getInt(2) != 0,
                if (it.isNull(3)) null else it.getInt(3))
        }

    fun profiles(context: Context): List<LibraryProfile> =
        database(context).rawQuery("SELECT id,name,child,max_rating FROM profiles ORDER BY child,name", null).use {
            buildList {
                while (it.moveToNext()) add(LibraryProfile(it.getString(0), it.getString(1), it.getInt(2) != 0,
                    if (it.isNull(3)) null else it.getInt(3)))
            }
        }

    fun hasPin(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains("pin")

    /** A guardian must establish a PIN before creating a child profile. */
    @Synchronized fun setPin(context: Context, oldPin: String?, newPin: String): Boolean {
        if (newPin.length !in 4..12 || !newPin.all(Char::isDigit)) return false
        if (hasPin(context) && !verifyPin(context, oldPin)) return false
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val hash = derivePin(newPin, salt)
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("salt", android.util.Base64.encodeToString(salt, android.util.Base64.NO_WRAP))
            .putString("pin", android.util.Base64.encodeToString(hash, android.util.Base64.NO_WRAP)).commit()
    }

    fun verifyPin(context: Context, pin: String?): Boolean {
        if (pin == null) return false
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return runCatching {
            val salt = android.util.Base64.decode(prefs.getString("salt", null), android.util.Base64.NO_WRAP)
            val expected = android.util.Base64.decode(prefs.getString("pin", null), android.util.Base64.NO_WRAP)
            MessageDigest.isEqual(expected, derivePin(pin, salt))
        }.getOrDefault(false)
    }

    private fun derivePin(pin: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, 120_000, 256)
        return try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).encoded }
        finally { spec.clearPassword() }
    }

    @Synchronized fun createProfile(context: Context, name: String, child: Boolean, maxRating: Int?, pin: String?): LibraryProfile? {
        if (name.isBlank() || (child && (maxRating !in listOf(0, 10, 12, 14, 16, 18) || !verifyPin(context, pin)))) return null
        if (activeProfile(context).child && !verifyPin(context, pin)) return null
        val profile = LibraryProfile(UUID.randomUUID().toString(), name.trim().take(80), child, if (child) maxRating else null)
        val values = ContentValues().apply {
            put("id", profile.id); put("name", profile.name); put("child", if (child) 1 else 0)
            put("max_rating", profile.maxRating)
        }
        database(context).insertOrThrow("profiles", null, values)
        return profile
    }

    @Synchronized fun switchProfile(context: Context, id: String, pin: String? = null): Boolean {
        val current = activeProfile(context)
        val target = profile(context, id) ?: return false
        if (current.child && current.id != target.id && !verifyPin(context, pin)) return false
        if (current.id == target.id) return true
        database(context).execSQL("UPDATE entries SET session=NULL WHERE session IS NOT NULL")
        val changed = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("active", id).commit()
        if (changed) {
            butter.droid.base.vlc.RemotePlaybackBridge.invalidateProfile()
            butter.droid.base.beaming.BeamManager.invalidateProfile()
            TorrentService.refreshDownloadsForProfile()
            notifyWatchNext(context)
        }
        return changed
    }

    @Synchronized fun deleteProfile(context: Context, id: String, pin: String?): Boolean {
        if (id == DEFAULT_PROFILE || id == activeProfileId(context) || !verifyPin(context, pin)) return false
        val db = database(context)
        db.beginTransaction()
        try {
            for (table in listOf("entries", "collections", "members")) db.delete(table, "profile=?", arrayOf(id))
            db.delete("profiles", "id=?", arrayOf(id))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        return true
    }

    /** The audience score is never used as an age certification. */
    fun rating(media: Media): Int? {
        val value = media.ageRating ?: (media as? Movie)?.certification ?: return null
        return when (value.trim().uppercase(java.util.Locale.ROOT).removePrefix("BR:").removePrefix("US:").trim()) {
            "L", "G", "TV-Y", "TV-G" -> 0
            "10", "TV-Y7" -> 10
            "12", "PG-13", "TV-14" -> 12
            "14", "PG", "TV-PG" -> 14
            "16", "R" -> 16
            "18", "NC-17", "TV-MA" -> 18
            else -> null
        }
    }

    fun allows(context: Context, media: Media?, profileId: String = activeProfileId(context)): Boolean {
        val profile = profile(context, profileId) ?: return false
        return allows(context, media, profile)
    }

    fun allows(context: Context, media: Media?, profile: LibraryProfile): Boolean {
        return ProfilePolicy.allows(profile, media?.let { rating(context, it) })
    }

    /** Both the series and the episode must remain authorized for the active profile. */
    fun allowsEpisode(context: Context, show: Show?, episode: Episode?, profileId: String): Boolean =
        show != null && episode != null && activeProfileId(context) == profileId &&
            allows(context, show, profileId) && allows(context, episode, profileId) &&
            activeProfileId(context) == profileId

    private fun rating(context: Context, media: Media): Int? {
        val id = media.videoId?.takeIf { it.isNotBlank() } ?: return rating(media)
        val key = "rating:${media.getProviderType()}:$id"
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val current = rating(media)
        if (current != null) {
            if (prefs.getInt(key, -1) != current) prefs.edit().putInt(key, current).apply()
            return current
        }
        return prefs.getInt(key, -1).takeIf { it >= 0 }
            ?: (media as? Episode)?.imdbId?.let { seriesId ->
                prefs.getInt("rating:${media.getProviderType()}:$seriesId", -1).takeIf { it >= 0 }
            }
    }

    fun getLanguage(context: Context, profileId: String, kind: String): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("language:$profileId:$kind", null)

    fun setLanguage(context: Context, profileId: String, kind: String, value: String) {
        if (profile(context, profileId) != null) context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString("language:$profileId:$kind", value).apply()
    }

    @Synchronized fun beginSession(context: Context, info: StreamInfo, profileId: String = activeProfileId(context)): String {
        if (profileId != activeProfileId(context) || !allows(context, info.getMedia(), profileId)) return ""
        val db = database(context)
        val key = key(info)
        // Import a legacy position before creating the new row. Existing rows take precedence.
        if (profileId == DEFAULT_PROFILE) position(context, info)
        ensureEntry(db, profileId, key, info, info.getMedia()?.let { rating(context, it) })
        val token = UUID.randomUUID().toString()
        val values = ContentValues().apply {
            put("session", token); put("info", encodeInfo(info)); put("deleted", 0)
            info.getMedia()?.let { rating(context, it) }?.let { put("rating", it) }
        }
        db.update("entries", values, "profile=? AND id=?", arrayOf(profileId, key.storageId))
        return token
    }

    /** Clear the checkpoint while retaining the token until the engine actually ends. */
    @Synchronized fun clearCheckpoint(context: Context, info: StreamInfo, sessionId: String) {
        if (sessionId.isEmpty()) return
        val db = database(context)
        val profile = activeProfileId(context)
        val key = key(info)
        val values = ContentValues().apply {
            put("position", 0)
            put("continuing", 0)
            put("updated", nextUpdated(db, profile, key))
        }
        if (db.update("entries", values, "profile=? AND id=? AND session=?",
                arrayOf(profile, key.storageId, sessionId)) > 0) notifyWatchNext(context)
    }

    @Synchronized fun saveProgress(context: Context, info: StreamInfo, sessionId: String, positionMs: Long, durationMs: Long?) {
        if (sessionId.isEmpty() || positionMs <= 0) return
        val db = database(context)
        val profile = activeProfileId(context)
        val key = key(info)
        val values = ContentValues().apply {
            put("position", positionMs.coerceAtLeast(0))
            put("duration", durationMs?.takeIf { it > 0 })
            put("continuing", if (PlaybackResumeStore.isRecentEligible(info)) 1 else 0)
            put("completed", 0); put("deleted", 0)
            put("watched", System.currentTimeMillis()); put("updated", nextUpdated(db, profile, key))
        }
        if (db.update("entries", values, "profile=? AND id=? AND session=?", arrayOf(profile, key.storageId, sessionId)) > 0) {
            notifyWatchNext(context)
        }
    }

    @Synchronized fun complete(context: Context, info: StreamInfo, sessionId: String) {
        if (sessionId.isEmpty()) return
        val db = database(context)
        val profile = activeProfileId(context)
        val key = key(info)
        val values = ContentValues().apply {
            put("position", 0); put("continuing", 0); put("completed", 1)
            put("watched", System.currentTimeMillis()); put("updated", nextUpdated(db, profile, key))
            putNull("session")
        }
        if (db.update("entries", values, "profile=? AND id=? AND session=?",
            arrayOf(profile, key.storageId, sessionId)) > 0) notifyWatchNext(context)
    }

    @Synchronized fun position(context: Context, info: StreamInfo): Long {
        val profile = activeProfileId(context)
        val db = database(context)
        val key = key(info)
        val stored = db.rawQuery("SELECT position FROM entries WHERE profile=? AND id=?", arrayOf(profile, key.storageId)).use {
            if (it.moveToFirst()) it.getLong(0) else null
        }
        if (profile != DEFAULT_PROFILE) return stored ?: 0
        val migration = "legacy-position:${key.storageId}"
        if (hasMigration(db, migration)) return stored ?: 0
        if (stored != null && stored > 0) {
            db.execSQL("INSERT OR IGNORE INTO migrations VALUES (?)", arrayOf(migration))
            return stored
        }
        val legacy = PlaybackResumeStore.legacyPosition(context, info)
        db.beginTransaction()
        try {
            if (legacy > 0) {
                ensureEntry(db, profile, key, info)
                val values = ContentValues().apply {
                    put("position", legacy); put("updated", System.currentTimeMillis())
                    put("continuing", if (PlaybackResumeStore.isRecentEligible(info)) 1 else 0)
                }
                db.update("entries", values, "profile=? AND id=?", arrayOf(profile, key.storageId))
            }
            db.execSQL("INSERT OR IGNORE INTO migrations VALUES (?)", arrayOf(migration))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        return if (legacy > 0) legacy else stored ?: 0
    }

    @Synchronized fun setFlags(context: Context, info: StreamInfo, favorite: Boolean? = null, later: Boolean? = null) {
        val profile = activeProfileId(context)
        if (!allows(context, info.getMedia(), profile)) return
        val db = database(context)
        val key = key(info)
        ensureEntry(db, profile, key, info, info.getMedia()?.let { rating(context, it) })
        val values = ContentValues().apply {
            favorite?.let { put("favorite", if (it) 1 else 0) }
            later?.let { put("later", if (it) 1 else 0) }
            put("deleted", 0); put("updated", nextUpdated(db, profile, key))
        }
        db.update("entries", values, "profile=? AND id=?", arrayOf(profile, key.storageId))
    }

    @Synchronized fun removeFromContinue(context: Context, info: StreamInfo, restart: Boolean = false) {
        val db = database(context)
        val profile = activeProfileId(context)
        val key = key(info)
        if (profile == DEFAULT_PROFILE) db.execSQL("INSERT OR IGNORE INTO migrations VALUES (?)",
            arrayOf("legacy-position:${key.storageId}"))
        val values = ContentValues().apply {
            put("continuing", 0); putNull("session"); put("updated", nextUpdated(db, profile, key))
            if (restart) { put("position", 0); put("completed", 0) }
        }
        db.update("entries", values, "profile=? AND id=?", arrayOf(profile, key.storageId))
        notifyWatchNext(context)
    }

    @Synchronized fun clearHistory(context: Context) {
        database(context).execSQL("UPDATE entries SET watched=0, updated=MAX(updated+1, ?) WHERE profile=? AND watched>0",
            arrayOf<Any>(System.currentTimeMillis(), activeProfileId(context)))
    }

    fun entries(context: Context, profileId: String = activeProfileId(context)): List<Entry> {
        val profile = profile(context, profileId) ?: return emptyList()
        return database(context).rawQuery(
            "SELECT key_json,title,rating,position,duration,completed,continuing,favorite,later,deleted,updated,info,watched,session FROM entries WHERE profile=? ORDER BY updated DESC",
            arrayOf(profileId)).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val key = decodeKey(cursor.getString(0)) ?: continue
                    val rating = if (cursor.isNull(2)) null else cursor.getInt(2)
                    if (!ProfilePolicy.allows(profile, rating)) continue
                    val record = LibraryRecord(key, cursor.getString(1), rating, cursor.getLong(3),
                        if (cursor.isNull(4)) null else cursor.getLong(4), cursor.getInt(5) != 0,
                        cursor.getInt(6) != 0, cursor.getInt(7) != 0, cursor.getInt(8) != 0,
                        cursor.getInt(9) != 0, cursor.getLong(10), watchedAt = cursor.getLong(12))
                    add(Entry(record, decodeInfo(cursor.getBlob(11)), cursor.getLong(12), cursor.getString(13)))
                }
            }
        }
    }

    fun recentMedia(context: Context): List<StreamInfo> = entries(context)
        .filter { it.record.continueWatching && !it.record.deleted }.mapNotNull { it.info }

    private fun collectionNames(db: SQLiteDatabase, profile: String, id: String): Set<String> =
        db.rawQuery("SELECT collection FROM members WHERE profile=? AND id=? ORDER BY collection",
            arrayOf(profile, id)).use { cursor -> buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) } }

    @Synchronized fun exportRecords(context: Context, profileId: String): List<LibraryRecord> {
        val db = database(context)
        val names = mutableMapOf<String, MutableSet<String>>()
        db.rawQuery("SELECT id,collection FROM members WHERE profile=? ORDER BY collection", arrayOf(profileId)).use {
            while (it.moveToNext()) names.getOrPut(it.getString(0)) { linkedSetOf() }.add(it.getString(1))
        }
        return entries(context, profileId).map { it.record }.filter { it.key.kind != LibraryKind.LOCAL }
            .map { it.copy(collections = names[it.key.storageId].orEmpty()) }
    }

    private fun syncRecord(db: SQLiteDatabase, profile: String, key: LibraryKey): LibraryRecord? {
        val record = db.rawQuery(
            "SELECT title,rating,position,duration,completed,continuing,favorite,later,deleted,updated,watched FROM entries WHERE profile=? AND id=?",
            arrayOf(profile, key.storageId),
        ).use {
            if (!it.moveToFirst()) null else LibraryRecord(key, it.getString(0),
                if (it.isNull(1)) null else it.getInt(1), it.getLong(2),
                if (it.isNull(3)) null else it.getLong(3), it.getInt(4) != 0, it.getInt(5) != 0,
                it.getInt(6) != 0, it.getInt(7) != 0, it.getInt(8) != 0, it.getLong(9), watchedAt = it.getLong(10))
        } ?: return null
        return record.copy(collections = collectionNames(db, profile, key.storageId))
    }

    @Synchronized fun applyRecord(context: Context, profileId: String, record: LibraryRecord): Boolean {
        if (profileId != activeProfileId(context)) return false
        val profile = profile(context, profileId) ?: return false
        if (!ProfilePolicy.allows(profile, record.rating) || record.updatedAt <= 0 || record.watchedAt < 0 ||
            record.collections.size > 64 || record.collections.any { it.isBlank() || it.length > 80 }) return false
        val db = database(context)
        val current = syncRecord(db, profileId, record.key)
        if (!LibrarySyncPolicy.accepts(current, record)) return false
        val values = ContentValues().apply {
            put("title", record.title); put("rating", record.rating)
            put("position", record.positionMs.coerceAtLeast(0)); put("duration", record.durationMs)
            put("completed", if (record.completed) 1 else 0); put("continuing", if (record.continueWatching) 1 else 0)
            put("favorite", if (record.favorite) 1 else 0); put("later", if (record.watchLater) 1 else 0)
            put("deleted", if (record.deleted) 1 else 0); put("updated", record.updatedAt); putNull("session")
            put("watched", if (record.deleted) 0L else record.watchedAt)
        }
        db.beginTransaction()
        try {
            ensureEntry(db, profileId, record.key, null)
            db.update("entries", values, "profile=? AND id=?", arrayOf(profileId, record.key.storageId))
            db.delete("members", "profile=? AND id=?", arrayOf(profileId, record.key.storageId))
            if (!record.deleted) for (name in record.collections) {
                db.execSQL("INSERT OR IGNORE INTO collections VALUES (?, ?)", arrayOf(profileId, name))
                db.execSQL("INSERT OR IGNORE INTO members VALUES (?, ?, ?)", arrayOf(profileId, name, record.key.storageId))
            }
            if (profileId == DEFAULT_PROFILE) db.execSQL("INSERT OR IGNORE INTO migrations VALUES (?)",
                arrayOf("legacy-position:${record.key.storageId}"))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        notifyWatchNext(context)
        return true
    }

    fun collections(context: Context): Map<String, Set<String>> {
        val db = database(context)
        val profile = activeProfileId(context)
        val names = db.rawQuery("SELECT name FROM collections WHERE profile=? ORDER BY name", arrayOf(profile)).use {
            buildList { while (it.moveToNext()) add(it.getString(0)) }
        }
        return names.associateWith { name ->
            db.rawQuery("SELECT id FROM members WHERE profile=? AND collection=?", arrayOf(profile, name)).use {
                buildSet { while (it.moveToNext()) add(it.getString(0)) }
            }
        }
    }

    @Synchronized fun setCollection(context: Context, name: String, info: StreamInfo, included: Boolean) {
        val collection = name.trim().take(80)
        val profile = activeProfileId(context)
        if (collection.isEmpty() || !allows(context, info.getMedia(), profile)) return
        val db = database(context)
        val key = key(info)
        db.beginTransaction()
        try {
            ensureEntry(db, profile, key, info, info.getMedia()?.let { rating(context, it) })
            db.execSQL("INSERT OR IGNORE INTO collections VALUES (?, ?)", arrayOf(profile, collection))
            if (included) db.execSQL("INSERT OR IGNORE INTO members VALUES (?, ?, ?)", arrayOf(profile, collection, key.storageId))
            else db.delete("members", "profile=? AND collection=? AND id=?", arrayOf(profile, collection, key.storageId))
            val now = System.currentTimeMillis()
            db.execSQL("UPDATE entries SET updated=MAX(updated+1, ?), deleted=0 WHERE profile=? AND id=?",
                arrayOf<Any>(now, profile, key.storageId))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        notifyWatchNext(context)
    }

    fun record(context: Context, info: StreamInfo): LibraryRecord? =
        entries(context).firstOrNull { it.record.key == key(info) }?.record

    @Synchronized fun deleteRecord(context: Context, info: StreamInfo) {
        val profile = activeProfileId(context)
        val db = database(context)
        val key = key(info)
        ensureEntry(db, profile, key, info)
        val values = ContentValues().apply {
            put("position", 0); putNull("duration"); put("completed", 0); put("continuing", 0)
            put("favorite", 0); put("later", 0); put("watched", 0); put("deleted", 1)
            put("updated", nextUpdated(db, profile, key)); putNull("session")
        }
        db.beginTransaction()
        try {
            if (profile == DEFAULT_PROFILE) db.execSQL("INSERT OR IGNORE INTO migrations VALUES (?)",
                arrayOf("legacy-position:${key.storageId}"))
            db.update("entries", values, "profile=? AND id=?", arrayOf(profile, key.storageId))
            db.delete("members", "profile=? AND id=?", arrayOf(profile, key.storageId))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        notifyWatchNext(context)
    }

    fun watchNextEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("watch-next", false)

    fun setWatchNextEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("watch-next", enabled).apply()
        notifyWatchNext(context)
    }

    private fun notifyWatchNext(context: Context) {
        val mode = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager ?: return
        if (mode.currentModeType != Configuration.UI_MODE_TYPE_TELEVISION) return
        val intent = Intent().setClassName(context.packageName, "butter.droid.tv.service.WatchNextReceiver")
        context.sendBroadcast(intent)
    }
}
