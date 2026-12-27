package butter.droid.base.torrent

import android.os.Parcel
import android.os.Parcelable
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Show

/** Playback arguments shared by the phone, TV, and external player integrations. */
class StreamInfo(
    initialMedia: Media?, show: Show?, torrentUrl: String?, torrentFile: String?,
    subtitleLanguage: String?, quality: String?, videoLocation: String?,
) : Parcelable {
    private var subtitleLanguage = subtitleLanguage
    private var qualityValue = quality
    private var automatic = false
    private var torrentUrlValue = torrentUrl
    private var torrentFileValue = torrentFile
    private var videoLocation = videoLocation
    private var title: String? = null
    private var imageUrl: String? = null
    private var headerImageUrl: String? = null
    private var showTitle: String? = null
    private var showEpisodeTitle: String? = null
    private var isShow = false
    private var color: Int? = -1
    private var media: Media? = null

    init {
        if (initialMedia != null) {
            media = initialMedia
            isShow = show != null
            if (show != null) {
                title = (show.title ?: "") + (initialMedia.title?.let { ": " + it } ?: "")
                imageUrl = show.image
                headerImageUrl = show.headerImage
                color = show.color
                showTitle = show.title ?: ""
                showEpisodeTitle = initialMedia.title ?: ""
            } else {
                title = initialMedia.title ?: ""
                imageUrl = initialMedia.image
                headerImageUrl = initialMedia.headerImage
                color = initialMedia.color
            }
        }
    }

    constructor(torrentUrl: String?) : this(null, null, torrentUrl, "", null, null, null)
    constructor(media: Media?, torrentUrl: String?, subtitleLanguage: String?, quality: String?) :
        this(media, null, torrentUrl, "", subtitleLanguage, quality, null)
    constructor(media: Media?, show: Show?, torrentUrl: String?, torrentFile: String?, subtitleLanguage: String?, quality: String?) :
        this(media, show, torrentUrl, torrentFile, subtitleLanguage, quality, null)

    private constructor(parcel: Parcel) : this(null, null, null, null, null, null, null) {
        subtitleLanguage = parcel.readString()
        // The serialized field order is kept compatible with existing saved state.
        val storedQuality = parcel.readString()
        automatic = storedQuality?.startsWith(AUTOMATIC_PREFIX) == true
        qualityValue = if (automatic) storedQuality?.removePrefix(AUTOMATIC_PREFIX) else storedQuality
        torrentUrlValue = parcel.readString()
        torrentFileValue = parcel.readString()
        videoLocation = parcel.readString()
        imageUrl = parcel.readString()
        headerImageUrl = parcel.readString()
        title = parcel.readString()
        isShow = parcel.readInt() == 1
        color = parcel.readInt()
        @Suppress("DEPRECATION")
        media = parcel.readParcelable(Media::class.java.classLoader)
        showTitle = parcel.readString()
        showEpisodeTitle = parcel.readString()
    }

    fun isShow() = isShow
    fun getTitle() = title
    fun getShowTitle() = showTitle
    fun getShowEpisodeTitle() = showEpisodeTitle
    fun getImageUrl() = imageUrl
    fun getHeaderImageUrl() = headerImageUrl
    fun getSubtitleLanguage() = subtitleLanguage
    fun getQuality() = qualityValue
    fun isAutomatic() = automatic
    fun markAutomatic(): StreamInfo = apply { automatic = true }
    fun getTorrentUrl() = torrentUrlValue
    fun getTorrentFile() = torrentFileValue
    fun getVideoLocation() = videoLocation
    fun getPaletteColor() = color
    fun getMedia() = media
    fun setSubtitleLanguage(value: String?) { subtitleLanguage = value }
    fun setVideoLocation(value: String?) { videoLocation = value }

    /** Keeps title metadata while discarding the old source's transient playback URL. */
    fun withSource(url: String?, file: String?, quality: String?): StreamInfo =
        StreamInfo(media, null, url, file, subtitleLanguage, quality, null).also { copy ->
            copy.title = title
            copy.imageUrl = imageUrl
            copy.headerImageUrl = headerImageUrl
            copy.showTitle = showTitle
            copy.showEpisodeTitle = showEpisodeTitle
            copy.isShow = isShow
            copy.color = color
        }
    override fun describeContents() = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeString(subtitleLanguage)
        // Preserve the existing parcel field order, including for previously saved state.
        dest.writeString(if (automatic) AUTOMATIC_PREFIX + qualityValue.orEmpty() else qualityValue)
        dest.writeString(getTorrentUrl())
        dest.writeString(getTorrentFile())
        dest.writeString(videoLocation)
        dest.writeString(imageUrl)
        dest.writeString(headerImageUrl)
        dest.writeString(title)
        dest.writeInt(if (isShow) 1 else 0)
        dest.writeInt(color ?: -1)
        dest.writeParcelable(media, flags)
        dest.writeString(showTitle)
        dest.writeString(showEpisodeTitle)
    }

    companion object {
        private const val AUTOMATIC_PREFIX = "__pct_automatic__:"
        @JvmStatic fun forVideo(media: Media?, location: String?) = StreamInfo(media, null, null, "", null, "", location)
        @JvmField val CREATOR: Parcelable.Creator<StreamInfo> = object : Parcelable.Creator<StreamInfo> {
            override fun createFromParcel(source: Parcel) = StreamInfo(source)
            override fun newArray(size: Int): Array<StreamInfo?> = arrayOfNulls(size)
        }
    }
}
