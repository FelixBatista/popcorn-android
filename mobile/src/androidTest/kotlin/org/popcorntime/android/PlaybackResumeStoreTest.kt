package org.popcorntime.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.torrent.StreamInfo
import butter.droid.base.utils.PlaybackResumeStore
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlaybackResumeStoreTest {
    @Test fun sharesMoviePositionAcrossSourcesAndSeparatesDirectLinks() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val movie = Movie().apply { videoId = "synthetic-${UUID.randomUUID()}"; title = "Synthetic movie" }
        val first = StreamInfo(movie, "magnet:?xt=first", null, "720p")
        val second = StreamInfo(movie, "magnet:?xt=second", null, "480p")
        val trailer = StreamInfo.forVideo(movie, "https://example.invalid/trailer")
        try {
            PlaybackResumeStore.save(context, first, 12000)
            assertEquals(12000L, PlaybackResumeStore.get(context, second))
            assertEquals(0L, PlaybackResumeStore.get(context, trailer))
            assertTrue(PlaybackResumeStore.getRecentEntries(context).any { it.info.getMedia()?.videoId == movie.videoId })
            PlaybackResumeStore.clear(context, second)
            assertEquals(0L, PlaybackResumeStore.get(context, first))
        } finally { PlaybackResumeStore.clear(context, first); PlaybackResumeStore.clear(context, trailer) }
    }
}
