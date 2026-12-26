// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.android

import android.content.Intent
import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import butter.droid.activities.VideoPlayerActivity
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.torrent.StreamInfo
import butter.droid.base.vlc.RemotePlaybackBridge
import java.io.File
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MobilePipRecreationTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    private fun withPlayer(block: (ActivityScenario<VideoPlayerActivity>) -> Unit) {
        val context = instrumentation.targetContext
        val video = File.createTempFile("plan3-pip-", ".mp4", context.cacheDir)
        try {
            instrumentation.context.assets.open("synthetic-playback.mp4").use { input ->
                video.outputStream().use { input.copyTo(it) }
            }
            val info = StreamInfo.forVideo(Movie().apply {
                videoId = "plan3-pip-recreation"
                title = "Synthetic playback"
            }, Uri.fromFile(video).toString())
            val intent = Intent(context, VideoPlayerActivity::class.java).putExtra(VideoPlayerActivity.INFO, info)
            ActivityScenario.launch<VideoPlayerActivity>(intent).use(block)
        } finally {
            video.delete()
        }
    }

    private fun awaitState(predicate: (RemotePlaybackBridge.State) -> Boolean): RemotePlaybackBridge.State {
        val deadline = SystemClock.elapsedRealtime() + 25_000
        while (SystemClock.elapsedRealtime() < deadline) {
            RemotePlaybackBridge.snapshot()?.takeIf(predicate)?.let { return it }
            SystemClock.sleep(100)
        }
        throw AssertionError("Playback did not reach expected state: ${RemotePlaybackBridge.snapshot()}")
    }

    private fun capture(): RemotePlaybackBridge.State {
        var result: RemotePlaybackBridge.State? = null
        instrumentation.runOnMainSync { result = RemotePlaybackBridge.capture() }
        return requireNotNull(result) { "No active playback session" }
    }

    @Test fun recreationPreservesPlayingAndPausedIntent() {
        withPlayer { scenario ->
            awaitState { it.ready && it.playing && it.positionMs >= 4000 }
            val beforePlaying = capture()
            scenario.recreate()
            val restoredPlaying = awaitState { it.ready && it.playing && it.mediaId == beforePlaying.mediaId &&
                it.sessionId != beforePlaying.sessionId && it.positionMs >= beforePlaying.positionMs - 2500 }
            assertTrue("Playing position was lost: $restoredPlaying", restoredPlaying.positionMs >= beforePlaying.positionMs - 2500)
            RemotePlaybackBridge.pause(restoredPlaying.sessionId)
            awaitState { it.ready && !it.playing && it.sessionId == restoredPlaying.sessionId }
            val beforePause = capture()
            scenario.recreate()
            val restoredPause = awaitState { it.ready && it.mediaId == beforePause.mediaId &&
                it.sessionId != beforePause.sessionId && !it.playing &&
                kotlin.math.abs(it.positionMs - beforePause.positionMs) <= 2500 }
            assertFalse("Paused playback resumed after recreation", restoredPause.playing)
            assertTrue("Paused position was lost: $restoredPause",
                kotlin.math.abs(restoredPause.positionMs - beforePause.positionMs) <= 2500)
            SystemClock.sleep(500)
            assertFalse("Paused playback resumed after recreation", capture().playing)
        }
    }

    @Test fun pictureInPictureKeepsPlaybackSession() {
        assumeTrue("PiP requires Android 8 or newer", Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
        assumeTrue("Device does not advertise PiP",
            instrumentation.targetContext.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE))
        withPlayer { scenario ->
            val before = awaitState { it.ready && it.playing && it.positionMs >= 1500 }
            var entered = false
            scenario.onActivity { entered = it.enterPictureInPictureMode(PictureInPictureParams.Builder().build()) }
            assumeTrue("Device or system policy denied PiP entry", entered)
            val deadline = SystemClock.elapsedRealtime() + 10_000
            var inPip = false
            while (!inPip && SystemClock.elapsedRealtime() < deadline) {
                scenario.onActivity { inPip = it.isInPictureInPictureMode }
                if (!inPip) SystemClock.sleep(100)
            }
            assertTrue("Activity did not enter PiP", inPip)
            awaitState { it.ready && it.playing && it.sessionId == before.sessionId && it.positionMs > before.positionMs }
            RemotePlaybackBridge.pause(before.sessionId)
            awaitState { it.sessionId == before.sessionId && !it.playing }
        }
    }
}
