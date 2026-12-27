// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers.media.models

import android.os.BadParcelableException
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
    @Transient @JvmField var originalLanguage: String? = null
    @Transient @JvmField var ageRating: String? = null
    @JvmField var isMovie: Boolean? = false
    @JvmField var image: String? = null
    @JvmField var fullImage: String? = null
    @JvmField var headerImage: String? = null
    @JvmField var subtitles: MutableMap<String, String>? = null
    @JvmField var color: Int = 0xff3f51b5.toInt()

    constructor()
    constructor(input: Parcel) {
        // Legacy parcels start with a String. Its length is -1 or nonnegative,
        // so this marker cannot collide with a valid legacy video ID.
        val start = input.dataPosition()
        val version = if (input.readInt() == PARCEL_MAGIC) {
            input.readInt().also {
                if (it != PARCEL_VERSION) throw BadParcelableException("Unsupported Media parcel version $it")
            }
        } else {
            input.setDataPosition(start)
            0
        }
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
        if (version >= 1) ageRating = input.readString()
        if (version >= 2) originalLanguage = input.readString()
    }

    @ProviderManager.ProviderType
    abstract fun getProviderType(): Int
    override fun describeContents() = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeInt(PARCEL_MAGIC)
        dest.writeInt(PARCEL_VERSION)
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
        dest.writeString(ageRating)
        dest.writeString(originalLanguage)
    }

    private companion object {
        // Outside the valid range of a Parcel String length and distinct from null (-1).
        const val PARCEL_MAGIC = Int.MIN_VALUE
        const val PARCEL_VERSION = 2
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
            seeds = input.readInt().takeIf { it >= 0 }
            peers = input.readInt().takeIf { it >= 0 }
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
            dest.writeInt(seeds ?: -1)
            dest.writeInt(peers ?: -1)
            dest.writeString(hash)
            dest.writeString(name)
            dest.writeString(quality)
            dest.writeString(source)
            dest.writeLong(sizeBytes)
        }
        companion object { @JvmField val CREATOR = parcelCreator(::Torrent) }
    }
}
