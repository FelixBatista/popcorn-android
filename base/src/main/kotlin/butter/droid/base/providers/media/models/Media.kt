// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers.media.models

import android.os.Parcel
import android.os.Parcelable
import butter.droid.base.manager.provider.ProviderManager

internal inline fun <reified T : Parcelable> parcelCreator(crossinline read: (Parcel) -> T): Parcelable.Creator<T> =
    object : Parcelable.Creator<T> {
        override fun createFromParcel(source: Parcel): T = read(source)
        override fun newArray(size: Int): Array<T?> = arrayOfNulls(size)
    }

/** Android catalog model retained for compatibility with existing saved parcels. */
abstract class Media : Parcelable {
    @JvmField var videoId: String? = null
    @JvmField var imdbId: String? = null
    @JvmField var title: String? = null
    @JvmField var title2: String? = null
    @JvmField var year: String? = null
    @JvmField var genre: String? = null
    @JvmField var rating: String? = null
    // Content certification is separate from the audience score and may be absent.
    @Transient @JvmField var ageRating: String? = null
    @JvmField var isMovie: Boolean? = false
    @JvmField var image: String? = null
    @JvmField var fullImage: String? = null
    @JvmField var headerImage: String? = null
    @JvmField var subtitles: MutableMap<String, String>? = null
    @JvmField var color: Int = 0xff3f51b5.toInt()

    constructor()
    constructor(input: Parcel) {
        videoId = input.readString()
        imdbId = input.readString()
        title = input.readString()
        title2 = input.readString()
        year = input.readString()
        genre = input.readString()
        rating = input.readString()
        isMovie = input.readInt() == 1
        image = input.readString()
        fullImage = input.readString()
        headerImage = input.readString()
        color = input.readInt()
        subtitles = HashMap<String, String>().apply {
            repeat(input.readInt().coerceAtLeast(0)) {
                val key = input.readString().orEmpty()
                put(key, input.readString().orEmpty())
            }
        }
    }

    @ProviderManager.ProviderType
    abstract fun getProviderType(): Int
    override fun describeContents() = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeString(videoId)
        dest.writeString(imdbId)
        dest.writeString(title)
        dest.writeString(title2)
        dest.writeString(year)
        dest.writeString(genre)
        dest.writeString(rating)
        dest.writeInt(if (isMovie == true) 1 else 2)
        dest.writeString(image)
        dest.writeString(fullImage)
        dest.writeString(headerImage)
        dest.writeInt(color)
        val values = subtitles
        dest.writeInt(values?.size ?: 0)
        values?.forEach { (key, value) -> dest.writeString(key); dest.writeString(value) }
    }

    class Torrent : Parcelable {
        var url: String? = null
        var file: String? = null
        var seeds: Int? = null
        var peers: Int? = null
        var hash: String? = null
        var name: String? = null
        var quality: String? = null
        var source: String? = null
        var sizeBytes: Long = 0

        constructor()
        constructor(url: String?, file: String?, seeds: Int?, peers: Int?, hash: String?) :
            this(url, file, seeds, peers, hash, "", "", "", 0)
        constructor(url: String?, file: String?, seeds: Int?, peers: Int?, hash: String?,
                    name: String?, quality: String?, source: String?, sizeBytes: Long) {
            this.url = url
            this.file = file
            this.seeds = seeds
            this.peers = peers
            this.hash = hash
            this.name = name
            this.quality = quality
            this.source = source
            this.sizeBytes = sizeBytes
        }
        constructor(url: String?, file: String?, seeds: Int?, peers: Int?) :
            this(url, file, seeds, peers, "")
        constructor(input: Parcel) {
            url = input.readString()
            file = input.readString()
            seeds = input.readInt()
            peers = input.readInt()
            hash = input.readString()
            name = input.readString()
            quality = input.readString()
            source = input.readString()
            sizeBytes = input.readLong()
        }

        override fun describeContents() = 0
        override fun writeToParcel(dest: Parcel, flags: Int) {
            dest.writeString(url)
            dest.writeString(file)
            dest.writeInt(seeds ?: 0)
            dest.writeInt(peers ?: 0)
            dest.writeString(hash)
            dest.writeString(name)
            dest.writeString(quality)
            dest.writeString(source)
            dest.writeLong(sizeBytes)
        }
        companion object { @JvmField val CREATOR = parcelCreator(::Torrent) }
    }
}
