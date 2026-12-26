// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers.media.models

import android.os.Parcel
import butter.droid.base.manager.provider.ProviderManager
import java.util.LinkedList

class Show : Media {
    enum class Status { CONTINUING, ENDED, CANCELED, NOT_AIRED_YET, UNKNOWN }
    @JvmField var airDay: String? = ""
    @JvmField var airTime: String? = ""
    @JvmField var status: Status? = Status.UNKNOWN
    @JvmField var runtime: String? = ""
    @JvmField var network: String? = ""
    @JvmField var country: String? = ""
    @JvmField var tvdbId: String? = ""
    @JvmField var synopsis: String? = "No synopsis available"
    @JvmField var seasons: Int? = 0
    @JvmField var episodes: LinkedList<Episode> = LinkedList()
    private var certification: String? = "n/a"

    constructor() : super()
    private constructor(input: Parcel) : super(input) {
        airDay = input.readString()
        airTime = input.readString()
        runtime = input.readString()
        status = Status.values().getOrNull(input.readInt())
        network = input.readString()
        country = input.readString()
        tvdbId = input.readString()
        imdbId = input.readString()
        synopsis = input.readString()
        certification = input.readString()
        seasons = input.readInt()
        repeat(input.readInt().coerceAtLeast(0)) {
            @Suppress("DEPRECATION")
            val episode = input.readParcelable<Episode>(Episode::class.java.classLoader)
            if (episode != null) episodes.add(episode)
        }
    }

    /** A show header without the entire episode catalog, for dialog arguments. */
    fun forEpisodeDialog(): Show = Show().also { copy ->
        copy.videoId = videoId
        copy.imdbId = imdbId
        copy.ageRating = ageRating
        copy.title = title
        copy.image = image
        copy.fullImage = fullImage
        copy.headerImage = headerImage
        copy.color = color
    }

    fun forPlayback(): Show = forEpisodeDialog().also { copy ->
        episodes.forEach { source ->
            copy.episodes.add(Episode().also { episode ->
                episode.videoId = source.videoId
                episode.imdbId = source.imdbId ?: imdbId
                episode.ageRating = source.ageRating ?: ageRating
                episode.imdbId = source.imdbId
                episode.title = source.title
                episode.showName = title
                episode.season = source.season
                episode.episode = source.episode
            })
        }
    }

    override fun getProviderType() = ProviderManager.PROVIDER_TYPE_SHOW
    override fun writeToParcel(dest: Parcel, flags: Int) {
        super.writeToParcel(dest, flags)
        dest.writeString(airDay)
        dest.writeString(airTime)
        dest.writeString(runtime)
        dest.writeInt((status ?: Status.UNKNOWN).ordinal)
        dest.writeString(network)
        dest.writeString(country)
        dest.writeString(tvdbId)
        dest.writeString(imdbId)
        dest.writeString(synopsis)
        dest.writeString(certification)
        dest.writeInt(seasons ?: 0)
        dest.writeInt(episodes.size)
        episodes.forEach { dest.writeParcelable(it, flags) }
    }
    companion object { @JvmField val CREATOR = parcelCreator(::Show) }
}
