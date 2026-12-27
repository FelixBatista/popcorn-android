package org.popcorntime.desktop

import kotlinx.serialization.json.*
import org.popcorntime.shared.CatalogTitle
import org.popcorntime.shared.LibraryKey
import org.popcorntime.shared.LibraryKind
import org.popcorntime.shared.LibraryProfile
import org.popcorntime.shared.LibraryRecord
import org.popcorntime.shared.LibraryRecordCodec
import org.popcorntime.shared.ProfilePolicy
import org.popcorntime.shared.TitleType
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

data class DesktopLibraryEntry(
    val record: LibraryRecord,
    val title: CatalogTitle,
    val videoId: String,
    val localPath: String? = null,
    val localSource: String? = null,
)

/** Profile data is stored alongside the existing queue in the atomic desktop state file. */
class DesktopLibrary(private val store: AppStore) {
    companion object { const val DEFAULT_PROFILE = "default" }
    private val profiles = linkedMapOf(DEFAULT_PROFILE to LibraryProfile(DEFAULT_PROFILE, "Padrão"))
    private val entries = mutableMapOf<String, MutableMap<String, DesktopLibraryEntry>>()
    private val collections = mutableMapOf<String, MutableMap<String, MutableSet<String>>>()
    private val downloadTitles = mutableMapOf<String, CatalogTitle>()
    var activeId = DEFAULT_PROFILE
        private set

    init {
        runCatching { load() }
    }

    private fun load() {
        val root = Json.parseToJsonElement(store.setting("library.v1", "{}")).jsonObject
        root["profiles"]?.jsonArray?.forEach { value ->
            val item = value.jsonObject
            val id = item["id"]?.jsonPrimitive?.contentOrNull ?: return@forEach
            val name = item["name"]?.jsonPrimitive?.contentOrNull ?: return@forEach
            profiles[id] = LibraryProfile(id, name, item["child"]?.jsonPrimitive?.booleanOrNull == true,
                item["rating"]?.jsonPrimitive?.intOrNull)
        }
        activeId = root["active"]?.jsonPrimitive?.contentOrNull?.takeIf(profiles::containsKey) ?: DEFAULT_PROFILE
        root["entries"]?.jsonObject?.forEach { (profile, values) ->
            if (profile !in profiles) return@forEach
            val records = entries.getOrPut(profile) { linkedMapOf() }
            values.jsonArray.forEach { value ->
                val item = value.jsonObject
                val record = item["record"]?.jsonObject?.let(LibraryRecordCodec::decode) ?: return@forEach
                val title = item["title"]?.jsonObject?.let(::decodeTitle) ?: return@forEach
                val video = item["video"]?.jsonPrimitive?.contentOrNull ?: title.id
                records[record.key.storageId] = DesktopLibraryEntry(record, title, video,
                    item["path"]?.jsonPrimitive?.contentOrNull, item["source"]?.jsonPrimitive?.contentOrNull)
            }
        }
        root["downloadTitles"]?.jsonObject?.forEach { (id, value) ->
            (value as? JsonObject)?.let(::decodeTitle)?.let { downloadTitles[id] = it }
        }
        root["collections"]?.jsonObject?.forEach { (profile, values) ->
            if (profile !in profiles) return@forEach
            val names = collections.getOrPut(profile) { linkedMapOf() }
            values.jsonObject.forEach { (name, members) ->
                names[name] = members.jsonArray.mapNotNull { it.jsonPrimitive.contentOrNull }.toMutableSet()
            }
        }
    }

    private fun encodeTitle(title: CatalogTitle) = buildJsonObject {
        put("id", title.id); put("type", title.type.name); put("name", title.title)
        put("description", title.description); put("poster", title.poster); put("year", title.year)
        if (title.background.isNotBlank()) put("background", title.background)
        if (title.runtime.isNotBlank()) put("runtime", title.runtime)
        put("certification", title.certification)
        put("genres", JsonArray(title.genres.map(::JsonPrimitive)))
        put("cast", JsonArray(title.cast.map(::JsonPrimitive)))
        put("directors", JsonArray(title.directors.map(::JsonPrimitive)))
        title.durationMs?.let { put("duration", it) }
    }

    private fun decodeTitle(value: JsonObject): CatalogTitle? {
        fun text(key: String) = value[key]?.jsonPrimitive?.contentOrNull.orEmpty()
        fun list(key: String) = value[key]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
        val type = TitleType.entries.firstOrNull { it.name == text("type") } ?: return null
        return CatalogTitle(text("id"), type, text("name"), text("description"), text("poster"), text("year"),
            genres = list("genres"), cast = list("cast"), directors = list("directors"),
            certification = text("certification"), durationMs = value["duration"]?.jsonPrimitive?.longOrNull,
            background = text("background"), runtime = text("runtime"))
    }

    private fun persist() {
        val root = buildJsonObject {
            put("active", activeId)
            put("profiles", buildJsonArray {
                profiles.values.forEach { profile -> add(buildJsonObject {
                    put("id", profile.id); put("name", profile.name); put("child", profile.child)
                    profile.maxRating?.let { put("rating", it) }
                }) }
            })
            put("entries", buildJsonObject {
                entries.forEach { (profile, records) -> put(profile, buildJsonArray {
                    records.values.forEach { entry -> add(buildJsonObject {
                        put("record", LibraryRecordCodec.encode(entry.record))
                        put("title", encodeTitle(entry.title)); put("video", entry.videoId)
                        entry.localPath?.let { put("path", it) }
                        entry.localSource?.let { put("source", it) }
                    }) }
                }) }
            })
            put("downloadTitles", buildJsonObject {
                downloadTitles.forEach { (id, title) -> put(id, encodeTitle(title)) }
            })
            put("collections", buildJsonObject {
                collections.forEach { (profile, names) -> put(profile, buildJsonObject {
                    names.forEach { (name, ids) -> put(name, JsonArray(ids.map(::JsonPrimitive))) }
                }) }
            })
        }
        store.setSetting("library.v1", root.toString())
    }

    fun profiles(): List<LibraryProfile> = profiles.values.toList()
    fun activeProfile(): LibraryProfile = profiles.getValue(activeId)
    fun allows(title: CatalogTitle): Boolean = ProfilePolicy.allows(activeProfile(), age(title.certification))
    fun entries(): List<DesktopLibraryEntry> = entries[activeId].orEmpty().values
        .filter { ProfilePolicy.allows(activeProfile(), it.record.rating) && !it.record.deleted }
        .sortedByDescending { it.record.updatedAt }

    fun createProfile(name: String, child: Boolean, maxRating: Int?, pin: CharArray): Boolean {
        if (name.isBlank() || ((child || activeProfile().child) && !verifyPin(pin)) ||
            (child && maxRating !in listOf(0, 10, 12, 14, 16, 18))) return false
        val id = UUID.randomUUID().toString()
        profiles[id] = LibraryProfile(id, name.trim().take(40), child, maxRating)
        persist()
        return true
    }

    fun switchProfile(id: String, pin: CharArray): Boolean {
        if (id !in profiles || (activeProfile().child && !verifyPin(pin))) return false
        activeId = id
        persist()
        return true
    }

    fun setPin(pin: CharArray, oldPin: CharArray = charArrayOf()): Boolean {
        if (pin.size !in 4..12 || pin.any { !it.isDigit() } || (hasPin() && !verifyPin(oldPin))) return false
        val salt = ByteArray(16).also(SecureRandom()::nextBytes)
        val hash = derive(pin, salt)
        store.setSetting("library.pin.salt", Base64.getEncoder().encodeToString(salt))
        store.setSetting("library.pin.hash", Base64.getEncoder().encodeToString(hash))
        return true
    }

    fun deleteProfile(id: String, pin: CharArray): Boolean {
        if (id == DEFAULT_PROFILE || id == activeId || id !in profiles || !verifyPin(pin)) return false
        profiles.remove(id)
        entries.remove(id)
        collections.remove(id)
        persist()
        return true
    }

    fun saveDownloadTitle(id: String, title: CatalogTitle) {
        downloadTitles[id] = title
        persist()
    }
    fun downloadTitle(id: String): CatalogTitle? = downloadTitles[id]
    fun removeDownloadTitle(id: String) { downloadTitles.remove(id); persist() }

    fun hasPin() = store.setting("library.pin.hash", "").isNotBlank()

    fun verifyPin(pin: CharArray): Boolean = runCatching {
        val salt = Base64.getDecoder().decode(store.setting("library.pin.salt", ""))
        val expected = Base64.getDecoder().decode(store.setting("library.pin.hash", ""))
        salt.size == 16 && expected.size == 32 && MessageDigest.isEqual(expected, derive(pin, salt))
    }.getOrDefault(false)

    private fun derive(pin: CharArray, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin, salt, 120_000, 256)
        return try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded }
        finally { spec.clearPassword() }
    }

    fun key(title: CatalogTitle, videoId: String, edition: String? = null, local: Boolean = false): LibraryKey =
        LibraryKey("cinemeta", if (local) LibraryKind.LOCAL else if (title.type == TitleType.MOVIE)
            LibraryKind.MOVIE else LibraryKind.EPISODE, title.id,
            if (title.type == TitleType.SERIES) videoId else null, edition)

    private fun records(profile: String) = entries.getOrPut(profile) { linkedMapOf() }

    fun checkpoint(profile: String, title: CatalogTitle, video: String, key: LibraryKey,
                   position: Long, duration: Long?, completed: Boolean, localPath: String? = null,
                   localSource: String? = null, recordHistory: Boolean = true) {
        if (profile !in profiles || !ProfilePolicy.allows(profiles.getValue(profile), age(title.certification))) return
        val map = records(profile)
        val previous = map[key.storageId]?.record
        val length = duration?.takeIf { it > 0 }
        val bounded = position.coerceAtLeast(0).let { length?.let(it::coerceAtMost) ?: it }
        val now = System.currentTimeMillis()
        val record = LibraryRecord(
            key = key, title = title.title, rating = age(title.certification),
            positionMs = if (completed) 0 else bounded, durationMs = length, completed = completed,
            continueWatching = !completed && bounded > 0,
            favorite = previous?.favorite ?: false, watchLater = previous?.watchLater ?: false,
            updatedAt = now, collections = previous?.collections.orEmpty(),
            watchedAt = if (recordHistory && (completed || bounded > 0)) now else previous?.watchedAt ?: 0,
        )
        map[key.storageId] = DesktopLibraryEntry(record, title, video, localPath, localSource)
        persist()
    }

    /** Import a legacy position once the exact title or episode has been resolved. */
    fun resumePosition(profile: String, title: CatalogTitle, video: String, key: LibraryKey,
                       legacyKey: String, localPath: String? = null, localSource: String? = null): Long {
        val existing = entries[profile]?.get(key.storageId)
        if (existing != null) return existing.record.positionMs
        if (profile != DEFAULT_PROFILE || key.titleId != title.id) return 0
        val confirmed = when (key.kind) {
            LibraryKind.MOVIE -> title.type == TitleType.MOVIE && video == title.id
            LibraryKind.EPISODE -> key.episodeId == video && title.episodes.any { it.id == video }
            LibraryKind.LOCAL -> localPath != null || localSource != null
            LibraryKind.SERIES -> false
        }
        if (!confirmed) return 0
        val imported = "legacy.import." + legacyKey
        if (store.setting(imported, "") == "true") return 0
        val position = store.position(legacyKey)
        if (position <= 0) return 0
        checkpoint(profile, title, video, key, position, null, false, localPath, localSource, recordHistory = false)
        store.setSetting(imported, "true")
        return position
    }

    fun mark(title: CatalogTitle, favorite: Boolean? = null, later: Boolean? = null) {
        if (!allows(title)) return
        val key = LibraryKey("cinemeta", if (title.type == TitleType.MOVIE) LibraryKind.MOVIE else LibraryKind.SERIES, title.id)
        val map = records(activeId)
        val old = map[key.storageId]
        val record = (old?.record ?: LibraryRecord(key, title.title, age(title.certification)))
            .copy(favorite = favorite ?: old?.record?.favorite ?: false,
                watchLater = later ?: old?.record?.watchLater ?: false, updatedAt = System.currentTimeMillis())
        map[key.storageId] = DesktopLibraryEntry(record, title, title.id)
        persist()
    }

    fun removeFromContinue(key: LibraryKey) = update(key) { it.copy(continueWatching = false) }
    fun clearHistory() {
        val map = records(activeId)
        val now = System.currentTimeMillis()
        map.entries.toList().forEach { (key, entry) ->
            if (entry.record.watchedAt > 0) {
                val revision = maxOf(now, entry.record.updatedAt + 1)
                map[key] = entry.copy(record = entry.record.copy(watchedAt = 0, updatedAt = revision))
            }
        }
        persist()
    }
    private fun update(key: LibraryKey, change: (LibraryRecord) -> LibraryRecord) {
        val map = records(activeId)
        val old = map[key.storageId] ?: return
        map[key.storageId] = old.copy(record = change(old.record).copy(updatedAt = System.currentTimeMillis()))
        persist()
    }

    fun createCollection(name: String) {
        if (name.isBlank()) return
        collections.getOrPut(activeId) { linkedMapOf() }.getOrPut(name.trim().take(60)) { linkedSetOf() }
        persist()
    }

    fun addToCollection(name: String, key: LibraryKey) {
        if (name.isBlank() || entries().none { it.record.key == key }) return
        collections.getOrPut(activeId) { linkedMapOf() }.getOrPut(name.trim().take(60)) { linkedSetOf() }.add(key.storageId)
        persist()
    }

    fun collectionNames() = collections[activeId].orEmpty().keys.toList()
    fun collection(name: String) = entries().filter { it.record.key.storageId in collections[activeId]?.get(name).orEmpty() }

    private fun age(value: String): Int? = when (value.trim().uppercase().removePrefix("BR:").removePrefix("US:").trim()) {
        "L", "G", "TV-Y", "TV-G" -> 0
        "TV-Y7", "10" -> 10
        "12", "PG-13", "TV-14" -> 12
        "14", "PG", "TV-PG" -> 14
        "R", "16" -> 16
        "18", "NC-17", "TV-MA" -> 18
        else -> null
    }
}
