// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.utils

import android.os.BadParcelableException
import android.os.Parcel
import androidx.test.ext.junit.runners.AndroidJUnit4
import butter.droid.base.providers.media.models.Episode
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.providers.media.models.Show
import com.fasterxml.jackson.databind.ObjectMapper
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MediaParcelCompatibilityTest {
    @Suppress("DEPRECATION")
    @Test fun preservesRatingsForNestedAndAdjacentMedia() {
        val episode = Episode().apply { videoId = "episode"; ageRating = "TV-PG"; season = 1; this.episode = 2 }
        val show = Show().apply { videoId = "show"; ageRating = "TV-14"; episodes.add(episode) }
        val movie = Movie().apply { videoId = "movie"; ageRating = "12"; certification = "12" }
        val parcel = Parcel.obtain()
        try {
            parcel.writeParcelable(show, 0)
            parcel.writeParcelable(movie, 0)
            parcel.writeInt(8675309)
            parcel.setDataPosition(0)
            val restoredShow = parcel.readParcelable<Show>(Show::class.java.classLoader)!!
            val restoredMovie = parcel.readParcelable<Movie>(Movie::class.java.classLoader)!!
            assertEquals("TV-14", restoredShow.ageRating)
            assertEquals("TV-PG", restoredShow.episodes.single().ageRating)
            assertEquals(2, restoredShow.episodes.single().episode)
            assertEquals("12", restoredMovie.ageRating)
            assertEquals("12", restoredMovie.certification)
            assertEquals(8675309, parcel.readInt())
            assertFalse(ObjectMapper().valueToTree<com.fasterxml.jackson.databind.JsonNode>(movie).has("ageRating"))
            val playback = Show().apply {
                imdbId = "series-id"; ageRating = "TV-14"; episodes.add(Episode().apply { videoId = "episode-id" })
            }.forPlayback()
            assertEquals("series-id", playback.episodes.single().imdbId)
            assertEquals("TV-14", playback.episodes.single().ageRating)
        } finally { parcel.recycle() }
    }

    @Suppress("DEPRECATION")
    @Test fun readsLegacyNestedAndAdjacentParcelsWithoutConsumingFollowingFields() {
        val parcel = Parcel.obtain()
        try {
            // Legacy Show containing a legacy Episode, followed by a legacy Movie and a new Episode.
            parcel.writeString(Show::class.java.name)
            parcel.writeLegacyMedia("show", false)
            parcel.writeString("Mon"); parcel.writeString("20:00"); parcel.writeString("42")
            parcel.writeInt(Show.Status.ENDED.ordinal)
            parcel.writeString("network"); parcel.writeString("country"); parcel.writeString("tvdb")
            parcel.writeString("show-imdb"); parcel.writeString("synopsis"); parcel.writeString("TV-14")
            parcel.writeInt(1); parcel.writeInt(1)
            parcel.writeString(Episode::class.java.name)
            parcel.writeLegacyMedia("episode", false)
            parcel.writeInt(0); parcel.writeInt(2); parcel.writeInt(1)
            parcel.writeString("Episode"); parcel.writeString("overview"); parcel.writeString("tvdb")
            parcel.writeString("Show"); parcel.writeInt(0); parcel.writeInt(0)
            parcel.writeString(Movie::class.java.name)
            // A null first String in a legacy parcel must not look like the new marker.
            parcel.writeLegacyMedia(null, true)
            parcel.writeString("trailer"); parcel.writeString("90"); parcel.writeString("synopsis")
            parcel.writeString("PG-13"); parcel.writeInt(0)
            parcel.writeParcelable(Episode().apply { videoId = "new"; ageRating = "18" }, 0)
            parcel.writeInt(8675309)
            parcel.setDataPosition(0)
            val show = parcel.readParcelable<Show>(Show::class.java.classLoader)!!
            val movie = parcel.readParcelable<Movie>(Movie::class.java.classLoader)!!
            val newEpisode = parcel.readParcelable<Episode>(Episode::class.java.classLoader)!!
            assertEquals("show", show.videoId)
            assertNull(show.ageRating)
            assertEquals("episode", show.episodes.single().videoId)
            assertNull(show.episodes.single().ageRating)
            assertEquals(2, show.episodes.single().episode)
            assertNull(movie.videoId)
            assertNull(movie.ageRating)
            assertEquals("PG-13", movie.certification)
            assertEquals(12, LibraryStore.rating(movie))
            assertEquals("18", newEpisode.ageRating)
            assertEquals(8675309, parcel.readInt())
        } finally { parcel.recycle() }
    }

    @Test fun rejectsUnknownParcelVersion() {
        val parcel = Parcel.obtain()
        try {
            parcel.writeInt(Int.MIN_VALUE); parcel.writeInt(99); parcel.setDataPosition(0)
            try {
                Movie.CREATOR.createFromParcel(parcel)
                fail("Unknown parcel versions must be rejected")
            } catch (_: BadParcelableException) { }
        } finally { parcel.recycle() }
    }

    /** Exact pre-versioning Media layout, including a nonempty subtitles map. */
    private fun Parcel.writeLegacyMedia(id: String?, movie: Boolean) {
        writeString(id); writeString("imdb"); writeString("title"); writeString("title2")
        writeString("2024"); writeString("Drama"); writeString("8.0"); writeInt(if (movie) 1 else 2)
        writeString("image"); writeString("full"); writeString("header"); writeInt(123)
        writeInt(1); writeString("pt"); writeString("subtitle")
    }
}
