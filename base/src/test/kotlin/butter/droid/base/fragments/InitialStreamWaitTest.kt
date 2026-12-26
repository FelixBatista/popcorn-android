// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.fragments

import org.junit.Assert.*
import org.junit.Test

class InitialStreamWaitTest {
    @Test fun onlyVerifiedProgressRestartsTheWait() {
        val wait = InitialStreamWait()
        wait.reset(1000)
        assertEquals(InitialStreamWait.Stage.NONE, wait.stage(5999))
        assertEquals(InitialStreamWait.Stage.NOTICE, wait.stage(6000))
        assertFalse(wait.observe(0, 10000))
        assertTrue(wait.observe(512, 12000))
        assertFalse(wait.observe(512, 30000))
        assertEquals(InitialStreamWait.Stage.RETRY, wait.stage(42000))
        assertTrue(wait.observe(1024, 42001))
        assertEquals(InitialStreamWait.Stage.NONE, wait.stage(42001))
    }
}
