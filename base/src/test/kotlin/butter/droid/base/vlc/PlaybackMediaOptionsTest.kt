// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.vlc

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackMediaOptionsTest {
    @Test fun onlyHttpMp4FamilyUsesAvformat() {
        assertTrue(PlaybackMediaOptions.useHttpAvformat("http://127.0.0.1:8080/video.mp4"))
        assertTrue(PlaybackMediaOptions.useHttpAvformat("HTTPS://example.test/video.MOV?token=redacted"))
        assertTrue(PlaybackMediaOptions.useHttpAvformat("http://example.test/video.m4v"))
        assertTrue(PlaybackMediaOptions.useHttpAvformat("http://example.test/video.3gp"))
        assertFalse(PlaybackMediaOptions.useHttpAvformat("file:///video.mp4"))
        assertFalse(PlaybackMediaOptions.useHttpAvformat("http://example.test/video.mkv"))
        assertFalse(PlaybackMediaOptions.useHttpAvformat("http://example.mp4"))
        assertFalse(PlaybackMediaOptions.useHttpAvformat("http://example.test/video.mkv?name=video.mp4"))
    }
}
