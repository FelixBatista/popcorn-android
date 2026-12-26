// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.utils

import butter.droid.base.providers.media.models.Episode
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.torrent.StreamInfo
import org.junit.Assert.*
import org.junit.Test

class ManualSourcesTest {
    @Test fun excludesCurrentAndDuplicateTorrentsAcrossLanguages() {
        val current = Media.Torrent("magnet:old", "old.mp4", 10, 0)
        val alternative = Media.Torrent("magnet:new", "new.mp4", 20, 0)
        val movie = Movie().apply {
            title = "Movie"
            torrents = mutableMapOf(
                "en" to mutableMapOf("720p" to current, "1080p" to alternative),
                "pt" to mutableMapOf("720p" to current, "1080p" to alternative),
            )
        }
        val info = StreamInfo(movie, current.url, null, "720p")
        val choices = ManualSources.choices(info)
        assertEquals(1, choices.size)
        assertEquals("magnet:new", choices.single().torrent.url)
        assertEquals(1080, choices.single().option.height)
        assertNull(choices.single().option.edition)
        assertNull(choices.single().option.durationMs)
    }

    @Test fun sourceReplacementRetainsTitleAndDropsTransientLocation() {
        val episode = Episode().apply { title = "Episode"; videoId = "episode" }
        val original = StreamInfo.forVideo(episode, "http://127.0.0.1/old")
        val changed = original.withSource("magnet:new", "new.mp4", "1080p")
        assertEquals("Episode", changed.getTitle())
        assertSame(episode, changed.getMedia())
        assertEquals("magnet:new", changed.getTorrentUrl())
        assertNull(changed.getVideoLocation())
        assertEquals("http://127.0.0.1/old", original.getVideoLocation())
    }

    @Test fun localFilesCannotBeReopenedThroughTheTorrentLoader() {
        val info = StreamInfo(Movie(), "magnet:old", null, "720p")
        for (location in listOf("/video.mp4", "file:///video.mp4", "content://media/1")) {
            info.setVideoLocation(location)
            assertFalse(ManualSources.isStreaming(info))
            assertTrue(ManualSources.choices(info).isEmpty())
        }
    }
}
