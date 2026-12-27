// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.vlc

import org.junit.Assert.*
import org.junit.Test

class PlaybackSurfaceGateTest {
    @Test fun resumesLoadedMediaWithTheSameValidAttachedOutput() {
        val gate = PlaybackSurfaceGate()
        val session = gate.begin()
        gate.surfaceCreated(session)
        gate.surfaceDestroyed(session)
        assertFalse(gate.request(session, true))
        assertFalse(gate.reconcileForPlay(session, false, true, true))
        assertFalse(gate.reconcileForPlay(session, true, false, true))
        assertFalse(gate.reconcileForPlay(session, true, true, false))
        assertTrue(gate.reconcileForPlay(session, true, true, true))
        assertTrue(gate.request(session, true))
        gate.begin()
        assertFalse(gate.reconcileForPlay(session, true, true, true))
    }

    @Test fun startsOnlyAfterSurfaceAndOnlyOnce() {
        val gate = PlaybackSurfaceGate()
        val session = gate.begin()
        assertFalse(gate.request(session, true))
        assertTrue(gate.surfaceCreated(session))
        assertFalse(gate.surfaceCreated(session))
        assertTrue(gate.request(session, true))
        gate.surfaceDestroyed(session)
        assertFalse(gate.request(session, true))
        assertTrue(gate.surfaceCreated(session))
    }

    @Test fun handlesSynchronousCreationAndIgnoresOldCallbacks() {
        val gate = PlaybackSurfaceGate()
        val old = gate.begin()
        assertFalse(gate.surfaceCreated(old))
        assertTrue(gate.request(old, true))
        gate.surfaceDestroyed(old)
        assertFalse(gate.request(old, true))
        gate.cancel(old)
        assertFalse(gate.surfaceCreated(old))
        assertFalse(gate.request(old, true))
        val next = gate.begin()
        assertFalse(gate.request(next, true))
        assertFalse(gate.surfaceCreated(old))
        gate.surfaceDestroyed(old)
        assertTrue(gate.surfaceCreated(next))
        assertTrue(gate.request(next, true))
    }

    @Test fun audioAndCancelledRequestsDoNotWaitForVideo() {
        val gate = PlaybackSurfaceGate()
        val session = gate.begin()
        assertFalse(PlaybackSurfaceGate.needsSurface("content://media/1", "audio/mpeg"))
        assertFalse(PlaybackSurfaceGate.needsSurface("file:///song.MP3?x=1", null))
        assertTrue(PlaybackSurfaceGate.needsSurface("file:///song.mp3", "video/mp4"))
        assertTrue(PlaybackSurfaceGate.needsSurface("content://media/1", null))
        assertTrue(gate.request(session, false))
        assertFalse(gate.request(session, true))
        gate.discardRequest(session)
        assertFalse(gate.surfaceCreated(session))
        assertTrue(gate.request(session, true))
    }
}
