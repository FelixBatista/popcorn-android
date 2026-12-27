// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.fragments

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackStartGateTest {
    @Test fun startsWhenUrlIsReady() {
        val gate = PlaybackStartGate()
        assertNull(gate.getLocation())
        gate.serverReady(null)
        assertNull(gate.getLocation())
        gate.serverReady("http://localhost/video")
        assertEquals("http://localhost/video", gate.getLocation())
    }

    @Test fun ignoresEmptyUrls() {
        val gate = PlaybackStartGate()
        gate.serverReady("")
        assertNull(gate.getLocation())
    }
}
