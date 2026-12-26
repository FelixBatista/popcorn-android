// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.utils

import com.github.se_bastiaan.torrentstreamserver.StreamAccessPath
import org.junit.Assert.*
import org.junit.Test

class StreamAccessPathTest {
    @Test fun permitsOnlyNamedResourcesFromThisSession() {
        val access = StreamAccessPath()
        val other = StreamAccessPath()
        val video = access.path("video.mp4")
        assertTrue(access.matches(video, "video.mp4"))
        assertTrue(access.matches(access.path("video.srt"), "video.srt"))
        assertTrue(access.matches(access.path("video.vtt"), "video.vtt"))
        assertNotEquals(video, other.path("video.mp4"))
        assertFalse(access.matches(other.path("video.mp4"), "video.mp4"))
        assertFalse(access.matches("/video.mp4", "video.mp4"))
        assertFalse(access.matches(video, "video.mkv"))
        assertFalse(access.matches("$video/extra", "video.mp4"))
        assertFalse(access.matches(video.replace("/video.mp4", "/../video.mp4"), "video.mp4"))
        assertFalse(access.matches(video.replace("/video.mp4", "/video.mp4%2fother"), "video.mp4"))
    }
}
