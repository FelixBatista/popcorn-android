package org.popcorntime.shared

import kotlin.test.*

class PlaybackPolicyTest {
    @Test fun clampsPositionsAndProgress() {
        val state = PlaybackState(1, durationMs = 100)
        assertEquals(0L, state.withPosition(-1).positionMs)
        assertEquals(100L, state.withPosition(500).positionMs)
        assertEquals(0f, DownloadPolicy.progress(10, 0))
        assertEquals(1f, DownloadPolicy.progress(200, 100))
        assertEquals(DownloadPhase.PAUSED, DownloadPolicy.restorePhase(DownloadPhase.DOWNLOADING))
    }
}

class ResumePolicyTest {
    @Test fun waitsForDurationAndClearsCompletedMedia() {
        assertEquals(-1L, ResumePolicy.position(1000, 0))
        assertEquals(0L, ResumePolicy.position(9000, 10000))
        assertEquals(4000L, ResumePolicy.position(4000, 10000))
        assertEquals(0L, ResumePolicy.position(0, 0))
    }
}

class PlaybackCheckpointPolicyTest {
    @Test fun throttlesWritesAndClearsCompletedPlaybackOnce() {
        val policy = PlaybackCheckpointPolicy()
        assertEquals(PlaybackCheckpointPolicy.Action.NONE, policy.update(4000, 100000, 0, false))
        assertEquals(PlaybackCheckpointPolicy.Action.SAVE, policy.update(6000, 100000, 1000, false))
        assertEquals(PlaybackCheckpointPolicy.Action.NONE, policy.update(7000, 100000, 2000, false))
        assertEquals(PlaybackCheckpointPolicy.Action.SAVE, policy.update(7000, 100000, 6000, false))
        assertEquals(PlaybackCheckpointPolicy.Action.SAVE, policy.update(7100, 100000, 6100, true))
        assertEquals(PlaybackCheckpointPolicy.Action.CLEAR, policy.update(98000, 100000, 7000, false))
        assertEquals(PlaybackCheckpointPolicy.Action.NONE, policy.update(99000, 100000, 8000, false))
        policy.reset()
        assertEquals(PlaybackCheckpointPolicy.Action.CLEAR, policy.clear())
        assertEquals(PlaybackCheckpointPolicy.Action.NONE, policy.clear())
        assertEquals(PlaybackCheckpointPolicy.Action.SAVE, policy.update(10000, 100000, 9000, true))
        assertEquals(PlaybackCheckpointPolicy.Action.CLEAR, policy.clear())
    }
}
