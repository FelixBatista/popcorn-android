// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.shared

import kotlin.test.*

class PlaybackSessionTest {
    @Test fun stalledClockRecoversAndPauseResetsTheWatchdog() {
        val watchdog = PlaybackProgressWatchdog(5000)
        assertNull(watchdog.sample(0, 1000, true))
        assertNull(watchdog.sample(4999, 1000, true))
        assertEquals(PlaybackProgressWatchdog.Change.STALLED, watchdog.sample(5000, 1000, true))
        assertNull(watchdog.sample(7000, 1000, true))
        assertEquals(PlaybackProgressWatchdog.Change.RECOVERED, watchdog.sample(8000, 1500, true))
        assertNull(watchdog.sample(14000, 1500, false))
        assertNull(watchdog.sample(20000, 1500, true))
    }

    @Test fun staleEventsCannotReviveClosedOrReplacedSession() {
        val s = PlaybackSession()
        val old = s.prepare()
        val current = s.prepare()
        assertFalse(s.event(old, PlaybackPhase.PLAYING))
        s.event(current, PlaybackPhase.PLAYING)
        s.close()
        assertFalse(s.event(current, PlaybackPhase.PLAYING))
    }

    @Test fun pauseWhileWaitingCancelsAutomaticResume() {
        val s = PlaybackSession()
        val id = s.prepare()
        s.event(id, PlaybackPhase.BUFFERING, PlaybackWaitReason.DATA)
        assertTrue(s.intent(false))
        assertEquals(PlaybackWaitReason.NONE, s.state.waitReason)
        s.event(id, PlaybackPhase.PLAYING)
        assertFalse(s.state.wantsPlayback)
        assertEquals(PlaybackPhase.PAUSED, s.state.phase)
        assertFalse(s.intent(false))
        assertTrue(s.intent(true))
        assertEquals(PlaybackWaitReason.NONE, s.state.waitReason)
    }

    @Test fun seekingClearsAnObsoleteWaitReason() {
        val s = PlaybackSession()
        val id = s.prepare()
        s.sample(id, 1000, 100000, null, true)
        s.event(id, PlaybackPhase.BUFFERING, PlaybackWaitReason.NETWORK)
        val seek = s.seek(50000)!!
        assertEquals(PlaybackWaitReason.NONE, s.state.waitReason)
        assertTrue(s.seekComplete(id, seek, 50000))
        assertEquals(PlaybackWaitReason.NONE, s.state.waitReason)
    }

    @Test fun latestSeekWinsAndPauseSurvivesCompletion() {
        val s = PlaybackSession()
        val id = s.prepare()
        s.sample(id, 1000, 100000, null, true)
        val first = s.seek(40000)!!
        val second = s.seek(80000)!!
        s.intent(false)
        assertFalse(s.seekComplete(id, first, 40000))
        assertFalse(s.seekComplete(id, second, 40000))
        assertTrue(s.seekComplete(id, second, 80000))
        assertEquals(PlaybackPhase.PAUSED, s.state.phase)
        assertEquals(80000, s.state.positionMs)
    }

    @Test fun unknownDurationAndBufferAreNotInvented() {
        val s = PlaybackSession()
        val id = s.prepare()
        s.sample(id, -1, 0, -1, false)
        assertNull(s.state.durationMs)
        assertNull(s.state.bufferedPositionMs)
        assertNull(s.seek(5000))
        s.sample(id, 5000, 10000, 30000, true)
        assertEquals(10000, s.state.bufferedPositionMs)
    }
}
