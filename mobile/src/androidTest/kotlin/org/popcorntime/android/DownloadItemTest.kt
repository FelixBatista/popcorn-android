package org.popcorntime.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import butter.droid.base.providers.media.models.Episode
import butter.droid.base.providers.media.models.Media
import butter.droid.base.torrent.DownloadItem
import butter.droid.base.torrent.StreamInfo
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DownloadItemTest {
    @Test fun restoresEpisodeAndQueueState() {
        val episode = Episode().apply {
            videoId = "episode-1"; imdbId = "show-1"; showName = "Series"; title = "Episode"
            season = 2; this.episode = 3
            subtitles = hashMapOf("pt" to "https://example.invalid/sub.srt")
        }
        val torrent = Media.Torrent("magnet:?xt=test", "video.mp4", 1, 2, "hash", "video", "720p", "local", 123L)
        val item = DownloadItem.fromStreamInfo(StreamInfo(episode, "magnet:?xt=test", "pt", "720p"), torrent)
        item.setStatus(DownloadItem.PAUSED)
        item.setStorageDirectory("/tmp/queue")
        item.setFilePath("/tmp/queue/video.mp4")
        item.setProgress(200f); item.setSeeds(4); item.setSpeed(1234); item.setError(null)
        val restored = DownloadItem.fromJson(JSONObject(item.toJson().toString()))
        assertEquals(item.getId(), restored.getId())
        assertEquals(DownloadItem.PAUSED, restored.getStatus())
        assertEquals("/tmp/queue", restored.getStorageDirectory())
        assertEquals(100f, restored.getProgress(), 0f)
        assertEquals(4, restored.getSeeds())
        assertEquals("", restored.getError())
        assertFalse(restored.isFinishedFileAvailable())
        val playback = restored.toStreamInfo("http://127.0.0.1/video")
        val recovered = playback.getMedia() as Episode
        assertEquals("show-1", recovered.imdbId)
        assertEquals(2, recovered.season)
        assertEquals(3, recovered.episode)
        assertEquals("https://example.invalid/sub.srt", recovered.subtitles?.get("pt"))
        assertEquals("http://127.0.0.1/video", playback.getVideoLocation())
    }
    @Test fun preservesAutomaticProfileAndCertification() {
        val episode = Episode().apply {
            videoId = "episode-2"; imdbId = "show-1"; title = "Episode"; ageRating = "TV-PG"
        }
        val torrent = Media.Torrent("magnet:?xt=test", "video.mp4", 1, 2, "hash", "video", "720p", "local", 123L)
        val item = DownloadItem.fromStreamInfo(StreamInfo(episode, "magnet:?xt=test", null, "720p"), torrent)
        item.assignProfile("child", automatic = true)
        val restored = DownloadItem.fromJson(JSONObject(item.toJson().toString()))
        assertEquals("child", restored.getProfileId())
        assertTrue(restored.isAutomatic())
        assertEquals(item.getId(), restored.getId())
        assertEquals("TV-PG", restored.toStreamInfo(null).getMedia()?.ageRating)
    }

    @Test fun defaultsOlderQueueRecords() {
        val item = DownloadItem.fromJson(JSONObject())
        assertEquals(DownloadItem.QUEUED, item.getStatus())
        assertEquals("", item.getStorageDirectory())
        assertEquals(0f, item.getProgress(), 0f)
    }
}
