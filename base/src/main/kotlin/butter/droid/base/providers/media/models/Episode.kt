// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers.media.models

import android.os.Parcel
import butter.droid.base.manager.provider.ProviderManager

class Episode : Media {
    @JvmField var showName: String? = null
    @JvmField var aired: Int = 0
    @JvmField var episode: Int = 0
    @JvmField var season: Int = 0
    @JvmField var overview: String? = null
    @JvmField var dateBased: Boolean = false
    @JvmField var torrents: MutableMap<String, Torrent>? = HashMap()
    private var tvdbId: String? = null

    constructor() : super()
    private constructor(input: Parcel) : super(input) {
        aired = input.readInt()
        episode = input.readInt()
        season = input.readInt()
        title = input.readString()
        overview = input.readString()
        tvdbId = input.readString()
        showName = input.readString()
        dateBased = input.readInt() == 1
        repeat(input.readInt().coerceAtLeast(0)) {
            val key = input.readString().orEmpty()
            @Suppress("DEPRECATION")
            val torrent = input.readParcelable<Torrent>(Torrent::class.java.classLoader)
            if (torrent != null) torrents?.put(key, torrent)
        }
    }

    override fun getProviderType() = ProviderManager.PROVIDER_TYPE_SHOW
    override fun writeToParcel(dest: Parcel, flags: Int) {
        super.writeToParcel(dest, flags)
        dest.writeInt(aired)
        dest.writeInt(episode)
        dest.writeInt(season)
        dest.writeString(title)
        dest.writeString(overview)
        dest.writeString(tvdbId)
        dest.writeString(showName)
        dest.writeInt(if (dateBased) 1 else 0)
        val values = torrents
        dest.writeInt(values?.size ?: 0)
        values?.forEach { (key, torrent) -> dest.writeString(key); dest.writeParcelable(torrent, flags) }
    }
    companion object { @JvmField val CREATOR = parcelCreator(::Episode) }
}
