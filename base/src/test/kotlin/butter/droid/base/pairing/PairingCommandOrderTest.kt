// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.pairing

import org.junit.Assert.*
import org.junit.Test

class PairingCommandOrderTest {
    @Test fun rejectsRepeatedAndDelayedCommandsPerPeerAndSession() {
        val order = PairingCommandOrder()
        assertTrue(order.accept("first", "phone", 100))
        assertFalse(order.accept("first", "phone", 100))
        assertFalse(order.accept("first", "phone", 99))
        assertTrue(order.accept("first", "phone", 101))
        assertTrue(order.accept("first", "tablet", 1))
        assertTrue(order.accept("second", "phone", 1))
        assertFalse(order.accept("second", "phone", 1))
        assertFalse(order.accept("", "phone", 2))
        assertFalse(order.accept("second", "", 2))
        assertFalse(order.accept("second", "phone", 0))
    }

    @Test fun generatedCommandsAreStrictlyIncreasing() {
        val first = PairingCommandOrder.next()
        assertTrue(PairingCommandOrder.next() > first)
    }
}
