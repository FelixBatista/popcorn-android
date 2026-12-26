// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackLocationTest {
    @Test fun preservesContentAndOtherSupportedUris() {
        for (uri in listOf(
            "content://media/external/video/media/7",
            "CONTENT://example/video",
            "file:///storage/video.mp4",
            "http://127.0.0.1:8080/video",
            "https://example.test/video",
        )) assertEquals(uri, PlaybackLocation.normalize(uri))
    }

    @Test fun convertsFilesystemPaths() {
        assertEquals("file:///storage/video.mp4", PlaybackLocation.normalize("/storage/video.mp4"))
    }
}
