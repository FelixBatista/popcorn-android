// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.torrent

import android.content.Context
import butter.droid.base.providers.media.models.Episode
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.providers.media.models.Show
import butter.droid.base.utils.LibraryStore
import org.json.JSONException
import org.json.JSONObject
import java.io.File

/** Persistent metadata for one selected torrent file. */
class DownloadItem private constructor(
    private var id: String,
    private val title: String?,
    private val videoId: String?,
    private val image: String?,
    private val headerImage: String?,
    private val torrentUrl: String?,
    private val torrentFile: String?,
    private val quality: String?,
    private val source: String?,
    private val sizeBytes: Long,
    private val createdAt: Long,
) {
    private var currentStatus: String? = QUEUED
    private var directory = ""
    private var path = ""
    private var progressValue = 0f
    private var seedCount = 0
    private var speedValue = 0
    private var errorMessage = ""
    private var episode = false
    private var showId = ""
    private var showName = ""
    private var season = 0
    private var episodeNumber = 0
    private var subtitleLanguage = ""
    private var subtitleUrl = ""
    private var profileId: String? = null
    private var automatic = false
    private var ageRating: String? = null
    private var showPolicyId = ""
    private var showAgeRating: String? = null

    fun getId() = id
    fun getTitle() = title
    fun getVideoId() = videoId
    fun getImage() = image
    fun getHeaderImage() = headerImage
    fun getTorrentUrl() = torrentUrl
    fun getTorrentFile() = torrentFile
    fun getQuality() = quality
    fun getSource() = source
    fun getSizeBytes() = sizeBytes
    fun getCreatedAt() = createdAt
    fun getStatus() = currentStatus
    fun getStorageDirectory() = directory
    fun getFilePath() = path
    fun getProgress() = progressValue
    fun getSeeds() = seedCount
    fun getSpeed() = speedValue
    fun getError() = errorMessage
    fun getProfileId() = profileId
    fun isAutomatic() = automatic
    fun mediaKey() = videoId.orEmpty().ifEmpty { id }
    fun editionKey() = listOf(torrentUrl.orEmpty(), torrentFile.orEmpty(), quality.orEmpty()).joinToString("|")
    fun assignProfile(profile: String, automatic: Boolean = false) {
        if (profileId != null) return
        profileId = profile
        this.automatic = automatic
        if (automatic || profile != "default") id = "profile:${profile.length}:$profile:$id"
    }

    fun setStatus(status: String?) { currentStatus = status }
    fun setStorageDirectory(value: String?) { directory = value.orEmpty() }
    fun setFilePath(value: String?) { path = value.orEmpty() }
    fun setProgress(value: Float) { progressValue = value.coerceIn(0f, 100f) }
    fun setSeeds(value: Int) { seedCount = value }
    fun setSpeed(value: Int) { speedValue = value }
    fun setError(value: String?) { errorMessage = value.orEmpty() }

    fun isFinishedFileAvailable() = currentStatus == COMPLETED && path.isNotEmpty() && File(path).isFile

    /** Retain the series certification alongside the episode for future policy checks. */
    internal fun setShowForAuthorization(show: Show) {
        showPolicyId = show.videoId.orEmpty().ifBlank { show.imdbId.orEmpty() }
        showAgeRating = show.ageRating
    }

    private fun showForAuthorization(): Show = Show().apply {
        videoId = showPolicyId.ifBlank { showId }
        imdbId = showId
        ageRating = showAgeRating
        title = showName
    }

    /** Queue entries are playable only by their owner and under the current rating policy. */
    fun isAuthorizedFor(context: Context, profile: String = LibraryStore.activeProfileId(context)): Boolean {
        if (profile != LibraryStore.activeProfileId(context) || profileId != profile) return false
        val media = toStreamInfo(null).getMedia()
        return if (episode) LibraryStore.allowsEpisode(context, showForAuthorization(), media as? Episode, profile)
        else LibraryStore.allows(context, media, profile)
    }

    fun toJson(): JSONObject {
        val json = JSONObject()
        try {
            json.put("id", id)
            json.put("title", title)
            json.put("videoId", videoId)
            json.put("image", image)
            json.put("headerImage", headerImage)
            json.put("torrentUrl", torrentUrl)
            json.put("torrentFile", torrentFile)
            json.put("quality", quality)
            json.put("source", source)
            json.put("sizeBytes", sizeBytes)
            json.put("createdAt", createdAt)
            json.put("status", currentStatus)
            json.put("storageDirectory", directory)
            json.put("filePath", path)
            json.put("progress", progressValue)
            json.put("seeds", seedCount)
            json.put("speed", speedValue)
            json.put("error", errorMessage)
            json.put("episode", episode)
            json.put("showId", showId)
            json.put("showName", showName)
            json.put("season", season)
            json.put("episodeNumber", episodeNumber)
            json.put("subtitleLanguage", subtitleLanguage)
            json.put("subtitleUrl", subtitleUrl)
            json.put("profileId", profileId)
            json.put("automatic", automatic)
            json.put("ageRating", ageRating)
            json.put("showPolicyId", showPolicyId)
            json.put("showAgeRating", showAgeRating)
        } catch (_: JSONException) {
            // Preserve the readable fields if a legacy record contains a non-finite number.
        }
        return json
    }

    fun toStreamInfo(videoLocation: String?): StreamInfo {
        val media: Media
        var show: Show? = null
        if (episode) {
            media = Episode().apply {
                videoId = this@DownloadItem.videoId
                imdbId = showId
                showName = this@DownloadItem.showName
                title = this@DownloadItem.title
                image = this@DownloadItem.image
                headerImage = this@DownloadItem.headerImage
                season = this@DownloadItem.season
                episode = episodeNumber
            }
            show = showForAuthorization().apply {
                image = this@DownloadItem.image
                headerImage = this@DownloadItem.headerImage
            }
        } else {
            media = Movie().apply {
                videoId = this@DownloadItem.videoId
                imdbId = this@DownloadItem.videoId
                title = this@DownloadItem.title
                image = this@DownloadItem.image
                headerImage = this@DownloadItem.headerImage
            }
        }
        media.ageRating = ageRating
        if (media is Movie && !ageRating.isNullOrBlank()) media.certification = ageRating
        if (subtitleLanguage.isNotEmpty() && subtitleUrl.isNotEmpty()) {
            media.subtitles = hashMapOf(subtitleLanguage to subtitleUrl)
        }
        return StreamInfo(media, show, torrentUrl, torrentFile, subtitleLanguage.ifEmpty { null }, quality, videoLocation)
    }

    companion object {
        const val QUEUED = "queued"
        const val DOWNLOADING = "downloading"
        const val PAUSED = "paused"
        const val COMPLETED = "completed"
        const val ERROR = "error"

        @JvmStatic
        fun fromStreamInfo(info: StreamInfo, torrent: Media.Torrent): DownloadItem {
            val media = info.getMedia()
            val title = info.getTitle().takeUnless { it.isNullOrEmpty() } ?: torrent.name
            val quality = torrent.quality.takeUnless { it.isNullOrEmpty() } ?: info.getQuality()
            val id = "${torrent.url}\n${torrent.file}\n$quality"
            return DownloadItem(
                id, title, if (media == null) "" else media.videoId,
                if (media == null) "" else media.image,
                if (media == null) "" else media.headerImage,
                torrent.url, torrent.file, quality, torrent.source, torrent.sizeBytes, System.currentTimeMillis(),
            ).apply {
                ageRating = media?.ageRating
                if (ageRating.isNullOrBlank() && media is Movie)
                    ageRating = media.certification?.takeUnless { it.equals("n/a", true) }
                subtitleLanguage = info.getSubtitleLanguage().orEmpty()
                if (subtitleLanguage.isNotEmpty()) subtitleUrl = media?.subtitles?.get(subtitleLanguage).orEmpty()
                if (media is Episode) {
                    episode = true
                    showId = media.imdbId.orEmpty()
                    showName = media.showName.orEmpty()
                    season = media.season
                    episodeNumber = media.episode
                }
            }
        }

        @JvmStatic
        fun fromJson(json: JSONObject): DownloadItem = DownloadItem(
            json.optString("id", ""), json.optString("title", ""), json.optString("videoId", ""),
            json.optString("image", ""), json.optString("headerImage", ""), json.optString("torrentUrl", ""),
            json.optString("torrentFile", ""), json.optString("quality", ""), json.optString("source", ""),
            json.optLong("sizeBytes", 0), json.optLong("createdAt", System.currentTimeMillis()),
        ).apply {
            currentStatus = json.optString("status", QUEUED)
            directory = json.optString("storageDirectory", "")
            path = json.optString("filePath", "")
            progressValue = json.optDouble("progress", 0.0).toFloat()
            seedCount = json.optInt("seeds", 0)
            speedValue = json.optInt("speed", 0)
            errorMessage = json.optString("error", "")
            episode = json.optBoolean("episode", false)
            showId = json.optString("showId", "")
            showName = json.optString("showName", "")
            season = json.optInt("season", 0)
            episodeNumber = json.optInt("episodeNumber", 0)
            subtitleLanguage = json.optString("subtitleLanguage", "")
            subtitleUrl = json.optString("subtitleUrl", "")
            profileId = json.optString("profileId", "").takeIf(String::isNotBlank)
            automatic = json.optBoolean("automatic", false)
            ageRating = json.optString("ageRating", "").takeIf(String::isNotBlank)
            showPolicyId = json.optString("showPolicyId", "").ifBlank { showId }
            showAgeRating = json.optString("showAgeRating", "").takeIf(String::isNotBlank)
        }
    }
}
