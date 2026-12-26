package org.popcorntime.android

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.widget.SeekBar
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import butter.droid.R
import butter.droid.activities.VideoPlayerActivity
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.torrent.StreamInfo
import butter.droid.fragments.VideoPlayerFragment
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises the native player with a silent, locally packaged test pattern. */
@RunWith(AndroidJUnit4::class)
class LocalPlaybackTest {
    @Test fun resumesAfterRapidTransportCommands() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val video = File(context.cacheDir, "local-playback-test.mp4")
        instrumentation.context.assets.open("synthetic-playback.mp4").use { input ->
            video.outputStream().use { input.copyTo(it) }
        }
        try {
            val info = StreamInfo.forVideo(Movie().apply { videoId = "synthetic-playback"; title = "Test pattern" },
                Uri.fromFile(video).toString())
            val intent = Intent(context, VideoPlayerActivity::class.java).putExtra(VideoPlayerActivity.INFO, info)
            ActivityScenario.launch<VideoPlayerActivity>(intent).use { scenario ->
                fun position(): Int {
                    var value = 0
                    scenario.onActivity { value = it.findViewById<SeekBar>(R.id.control_bar).progress }
                    return value
                }
                fun awaitPosition(minimum: Int) {
                    val deadline = SystemClock.elapsedRealtime() + 30_000
                    while (SystemClock.elapsedRealtime() < deadline) {
                        if (position() >= minimum) return
                        SystemClock.sleep(250)
                    }
                    fail("Playback did not reach ${minimum}ms")
                }
                awaitPosition(1500)
                val before = position()
                scenario.onActivity { activity ->
                    val player = activity.supportFragmentManager.findFragmentById(R.id.video_fragment) as VideoPlayerFragment
                    player.pause()
                    player.play()
                }
                awaitPosition(before + 1500)
            }
        } finally { video.delete() }
    }
}
