// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchNextSupportTest {
    @Test fun requiresSupportedApiAndAccessibleProvider() {
        var queried = false
        assertFalse(WatchNextSupport.supported(25) { queried = true; true })
        assertFalse(queried)
        assertTrue(WatchNextSupport.supported(26) { true })
        assertFalse(WatchNextSupport.supported(35) { false })
        assertFalse(WatchNextSupport.supported(35) { throw SecurityException("Provider unavailable") })
    }
}
