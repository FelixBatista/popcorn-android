// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.android

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import butter.droid.activities.VideoPlayerActivity
import butter.droid.base.pairing.PairingRuntime
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.torrent.StreamInfo
import butter.droid.base.vlc.RemotePlaybackBridge
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class PausedHandoffPlaybackTest {
    @Test fun preparedPlaybackRemainsPausedUntilCommitted() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val video = File(context.cacheDir, "paused-handoff-test.mp4")
        instrumentation.context.assets.open("synthetic-playback.mp4").use { input ->
            video.outputStream().use { input.copyTo(it) }
        }
        try {
            val info = StreamInfo.forVideo(Movie().apply { videoId = "paused-test"; title = "Test" }, Uri.fromFile(video).toString())
            val intent = Intent(context, VideoPlayerActivity::class.java).putExtra(VideoPlayerActivity.INFO, info)
                .putExtra(PairingRuntime.HANDOFF_PAUSED, true)
            fun await(test: (RemotePlaybackBridge.State) -> Boolean): RemotePlaybackBridge.State {
                val deadline = SystemClock.elapsedRealtime() + 20_000
                while (SystemClock.elapsedRealtime() < deadline) {
                    RemotePlaybackBridge.snapshot()?.takeIf(test)?.let { return it }
                    SystemClock.sleep(100)
                }
                throw AssertionError("Playback did not reach expected state: ${RemotePlaybackBridge.snapshot()}")
            }
            ActivityScenario.launch<VideoPlayerActivity>(intent).use {
                val prepared = await { it.ready && !it.playing }
                SystemClock.sleep(500)
                assertFalse(RemotePlaybackBridge.snapshot()!!.playing)
                RemotePlaybackBridge.play(prepared.sessionId)
                await { it.sessionId == prepared.sessionId && it.playing }
            }
        } finally { video.delete() }
    }
}
