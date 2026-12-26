// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers.media.models

import android.os.Parcel
import butter.droid.base.manager.provider.ProviderManager

class Movie : Media {
    @JvmField var trailer: String? = ""
    @JvmField var runtime: String? = ""
    @JvmField var synopsis: String? = "No synopsis available"
    @JvmField var certification: String? = "n/a"
    @JvmField var torrents: MutableMap<String, MutableMap<String, Torrent>>? = HashMap()

    constructor() : super() { isMovie = true }
    private constructor(input: Parcel) : super(input) {
        trailer = input.readString()
        runtime = input.readString()
        synopsis = input.readString()
        certification = input.readString()
        repeat(input.readInt().coerceAtLeast(0)) {
            val key = input.readString().orEmpty()
            val values = HashMap<String, Torrent>()
            repeat(input.readInt().coerceAtLeast(0)) {
                val name = input.readString().orEmpty()
                @Suppress("DEPRECATION")
                val torrent = input.readParcelable<Torrent>(Torrent::class.java.classLoader)
                if (torrent != null) values[name] = torrent
            }
            torrents?.put(key, values)
        }
    }

    override fun getProviderType() = ProviderManager.PROVIDER_TYPE_MOVIE
    override fun writeToParcel(dest: Parcel, flags: Int) {
        super.writeToParcel(dest, flags)
        dest.writeString(trailer)
        dest.writeString(runtime)
        dest.writeString(synopsis)
        dest.writeString(certification)
        val values = torrents
        dest.writeInt(values?.size ?: 0)
        values?.forEach { (key, entries) ->
            dest.writeString(key)
            dest.writeInt(entries.size)
            entries.forEach { (name, torrent) -> dest.writeString(name); dest.writeParcelable(torrent, flags) }
        }
    }
    companion object { @JvmField val CREATOR = parcelCreator(::Movie) }
}
