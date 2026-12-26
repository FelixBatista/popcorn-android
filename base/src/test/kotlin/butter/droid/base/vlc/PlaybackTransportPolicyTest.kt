// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.vlc

import butter.droid.base.vlc.PlaybackTransportPolicy.Operation
import org.junit.Assert.*
import org.junit.Test

class PlaybackTransportPolicyTest {
    @Test fun playCannotReplacePendingRouteOrLoad() {
        val transport = PlaybackTransportPolicy()
        transport.pause()
        assertTrue(transport.defer(Operation.ROUTE))
        transport.play()
        assertFalse(transport.defer(Operation.PLAY))
        assertEquals(Operation.ROUTE, transport.pending)
        assertFalse(transport.shouldPauseOnPlaying())
        transport.clear()
        assertTrue(transport.defer(Operation.LOAD))
        assertFalse(transport.defer(Operation.PLAY))
        assertEquals(Operation.LOAD, transport.pending)
    }

    @Test fun pauseWinsOverLatePlayingAndSurvivesSurfaceRestoration() {
        val transport = PlaybackTransportPolicy()
        val surface = PlaybackSurfaceGate()
        val session = surface.begin()
        assertFalse(surface.request(session, true))
        assertTrue(transport.defer(Operation.ROUTE))
        transport.pause()
        assertTrue(surface.surfaceCreated(session))
        transport.clear()
        assertTrue(transport.shouldPauseOnPlaying())
        transport.play()
        assertFalse(transport.shouldPauseOnPlaying())
        transport.pause()
        assertTrue(transport.shouldPauseOnPlaying())
    }

    @Test fun newerRouteReplacesOlderOperationAndResetDropsStaleIntent() {
        val transport = PlaybackTransportPolicy()
        assertTrue(transport.defer(Operation.PLAY))
        assertTrue(transport.defer(Operation.ROUTE))
        assertEquals(Operation.ROUTE, transport.pending)
        transport.pause()
        transport.reset(true)
        assertNull(transport.pending)
        assertFalse(transport.shouldPauseOnPlaying())
    }

    @Test fun commandsBetweenStoppingAndAttachingOverrideRouteSnapshot() {
        val transport = PlaybackTransportPolicy()
        val beforePause = transport.commandVersion
        transport.pause()
        transport.applyRouteIntent(beforePause, true)
        assertTrue(transport.shouldPauseOnPlaying())
        val beforePlay = transport.commandVersion
        transport.play()
        transport.applyRouteIntent(beforePlay, false)
        assertFalse(transport.shouldPauseOnPlaying())
        transport.applyRouteIntent(transport.commandVersion, false)
        assertTrue(transport.shouldPauseOnPlaying())
    }
}
