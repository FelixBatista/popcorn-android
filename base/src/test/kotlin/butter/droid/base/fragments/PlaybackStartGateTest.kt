// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.fragments
import org.junit.Assert.*
import org.junit.Test

class PlaybackStartGateTest {
    @Test fun startsWhenServerIsReadyWithoutSubtitles() {
        val gate = PlaybackStartGate()
        assertNull(gate.getReadyLocation())
        gate.serverReady("http://localhost/video")
        assertEquals("http://localhost/video", gate.getReadyLocation())
    }
    @Test fun resumesWhenSubtitlesFinishAfterServerIsReady() {
        val gate = PlaybackStartGate()
        gate.subtitlesStarted()
        gate.serverReady("http://localhost/video")
        assertNull(gate.getReadyLocation())
        gate.subtitlesFinished()
        assertEquals("http://localhost/video", gate.getReadyLocation())
    }
    @Test fun waitsForServerWhenSubtitlesFinishFirst() {
        val gate = PlaybackStartGate()
        gate.subtitlesStarted()
        gate.subtitlesFinished()
        assertNull(gate.getReadyLocation())
        gate.serverReady("")
        assertNull(gate.getReadyLocation())
        gate.serverReady("http://localhost/video")
        assertEquals("http://localhost/video", gate.getReadyLocation())
    }
}
