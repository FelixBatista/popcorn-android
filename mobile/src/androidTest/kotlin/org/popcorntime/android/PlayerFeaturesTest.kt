// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.android

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import butter.droid.activities.VideoPlayerActivity
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.torrent.StreamInfo
import butter.droid.base.vlc.PlaybackMarkers
import butter.droid.base.vlc.RemotePlaybackBridge
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.popcorntime.shared.MarkerKind
import java.io.File

@RunWith(AndroidJUnit4::class)
class PlayerFeaturesTest {
    @Test fun remoteCommandsUseConfirmedSession() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val video = File(context.cacheDir, "plan3-player-test.mp4")
        instrumentation.context.assets.open("synthetic-playback.mp4").use { input ->
            video.outputStream().use { input.copyTo(it) }
        }
        try {
            val info = StreamInfo.forVideo(Movie().apply { videoId = "plan3-test"; title = "Test" }, Uri.fromFile(video).toString())
            val intent = Intent(context, VideoPlayerActivity::class.java).putExtra(VideoPlayerActivity.INFO, info)
            fun awaitState(test: (RemotePlaybackBridge.State) -> Boolean): RemotePlaybackBridge.State {
                val deadline = SystemClock.elapsedRealtime() + 20000
                while (SystemClock.elapsedRealtime() < deadline) {
                    val state = RemotePlaybackBridge.snapshot()
                    if (state != null && test(state)) return state
                    SystemClock.sleep(100)
                }
                throw AssertionError("Playback state did not reach expected condition. Last state: ${RemotePlaybackBridge.snapshot()}")
            }
            ActivityScenario.launch<VideoPlayerActivity>(intent).use {
                val playing = awaitState { it.ready && it.playing }
                assertEquals("plan3-test", playing.mediaId)
                RemotePlaybackBridge.pause(playing.sessionId)
                awaitState { it.sessionId == playing.sessionId && !it.playing }
                RemotePlaybackBridge.play("obsolete-session")
                SystemClock.sleep(300)
                assertFalse(RemotePlaybackBridge.snapshot()!!.playing)
                RemotePlaybackBridge.play(playing.sessionId)
                awaitState { it.sessionId == playing.sessionId && it.playing }
            }
            assertNull(RemotePlaybackBridge.snapshot())
        } finally { video.delete() }
    }

    @Test fun markersRequireMatchingEditionAndIgnoreMalformedEntries() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val video = File(context.cacheDir, "edition-test.mp4")
        val sidecar = File(context.cacheDir, "edition-test.mp4.markers.json")
        try {
            sidecar.writeText("""[
                {"kind":"INTRO","startMs":1000,"endMs":5000,"edition":"edition-test.mp4"},
                {"kind":"CREDITS","startMs":2000,"endMs":6000,"edition":"different.mp4"},
                {"kind":"INTRO","startMs":4000,"endMs":1000,"edition":"edition-test.mp4"}
            ]""")
            val markers = PlaybackMarkers.read(video)
            assertEquals(1, markers.size)
            assertEquals(MarkerKind.INTRO, markers.single().kind)
        } finally { sidecar.delete() }
    }
}
