package org.popcorntime.android

import android.os.Parcel
import androidx.test.ext.junit.runners.AndroidJUnit4
import butter.droid.base.providers.media.models.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MediaParcelTest {
    @Test fun preservesNestedTorrentAndEpisodeData() {
        val torrent = Media.Torrent("magnet:?xt=test", "video.mp4", 3, 4, "hash", "video", "720p", "local", 1234L)
        val movie = Movie().apply { title = "Synthetic movie"; torrents = hashMapOf("source" to hashMapOf("720p" to torrent)) }
        val episode = Episode().apply { title = "Episode"; season = 2; this.episode = 3; torrents!!["720p"] = torrent }
        val show = Show().apply { title = "Synthetic series"; status = Show.Status.ENDED; episodes.add(episode) }
        val parcel = Parcel.obtain()
        try {
            parcel.writeParcelable(movie, 0); parcel.writeParcelable(show, 0); parcel.setDataPosition(0)
            @Suppress("DEPRECATION")
            val restoredMovie = parcel.readParcelable<Movie>(Movie::class.java.classLoader)!!
            @Suppress("DEPRECATION")
            val restoredShow = parcel.readParcelable<Show>(Show::class.java.classLoader)!!
            assertEquals("Synthetic movie", restoredMovie.title)
            assertEquals(1234L, restoredMovie.torrents!!["source"]!!["720p"]!!.sizeBytes)
            assertEquals(Show.Status.ENDED, restoredShow.status)
            assertEquals(3, restoredShow.episodes.first.episode)
            assertEquals("video.mp4", restoredShow.episodes.first.torrents!!["720p"]!!.file)
            val playback = show.forPlayback()
            assertNotSame(episode, playback.episodes.first)
            assertEquals(2, playback.episodes.first.season)
        } finally { parcel.recycle() }
    }
}
