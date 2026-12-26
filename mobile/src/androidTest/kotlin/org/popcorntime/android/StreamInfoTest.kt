package org.popcorntime.android

import android.os.Parcel
import androidx.test.ext.junit.runners.AndroidJUnit4
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.torrent.StreamInfo
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StreamInfoTest {
    @Test fun preservesPlaybackArgumentsAcrossParcel() {
        val movie = Movie().apply { title = "Synthetic title" }
        val original = StreamInfo(movie, null, "magnet:?xt=test", "video.mp4", "en", "720p")
        original.setVideoLocation("http://127.0.0.1/video")
        val parcel = Parcel.obtain()
        try {
            original.writeToParcel(parcel, 0); parcel.setDataPosition(0)
            val restored = StreamInfo.CREATOR.createFromParcel(parcel)
            assertFalse(restored.isShow())
            assertEquals("Synthetic title", restored.getTitle())
            assertEquals("magnet:?xt=test", restored.getTorrentUrl())
            assertEquals("video.mp4", restored.getTorrentFile())
            assertEquals("720p", restored.getQuality())
            assertEquals("en", restored.getSubtitleLanguage())
            assertEquals("http://127.0.0.1/video", restored.getVideoLocation())
            assertEquals("Synthetic title", restored.getMedia()?.title)
        } finally { parcel.recycle() }
    }
}
