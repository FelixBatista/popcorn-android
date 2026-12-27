// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.vlc

import butter.droid.base.vlc.PlaybackStartLifecycle.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackStartLifecycleTest {
    @Test fun httpStartsWithoutTheDemuxerPauseOption() {
        assertFalse(PlaybackStartLifecycle.usePausedMediaOption("http://127.0.0.1/video"))
        assertFalse(PlaybackStartLifecycle.usePausedMediaOption("HTTPS://example.test/video"))
        assertTrue(PlaybackStartLifecycle.usePausedMediaOption("file:///video.mp4"))
    }

    private fun action(
        resumed: Boolean = false, pip: Boolean = false, engine: Boolean = false,
        ready: Boolean = true, loaded: Boolean = false, play: Boolean = false,
    ) = PlaybackStartLifecycle.action(resumed, pip, engine, ready, loaded, play)

    @Test fun engineCompletionAfterPauseWaitsForResumeOrPictureInPicture() {
        assertEquals(Action.NONE, action(engine = true, play = true))
        assertEquals(Action.LOAD, action(resumed = true, engine = true, play = true))
        assertEquals(Action.LOAD, action(pip = true, engine = true))
    }

    @Test fun playBeforeEngineOrMediaIsReadyDoesNotLoad() {
        assertEquals(Action.NONE, action(resumed = true, play = true))
        assertEquals(Action.NONE, action(resumed = true, engine = true, ready = false, play = true))
    }

    @Test fun explicitPlayAfterBackgroundingResumesOnlyWhenVisible() {
        assertEquals(Action.NONE, action(engine = true, loaded = true, play = true))
        assertEquals(Action.PLAY, action(resumed = true, engine = true, loaded = true, play = true))
        assertEquals(Action.NONE, action(resumed = true, engine = true, loaded = true))
    }

    @Test fun pauseDuringInitializationRemainsTheTransportIntent() {
        val transport = PlaybackTransportPolicy()
        transport.reset(true)
        transport.pause()
        assertEquals(Action.LOAD, action(resumed = true, engine = true, play = transport.wantsPlayback))
        assertEquals(true, transport.shouldPauseOnPlaying())
        transport.play()
        assertEquals(false, transport.shouldPauseOnPlaying())
    }
}
