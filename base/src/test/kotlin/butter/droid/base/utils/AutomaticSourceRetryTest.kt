// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class AutomaticSourceRetryTest {
    @Test fun magnetTrackersDoNotCreateAnotherAttempt() {
        val hash = "0123456789abcdef0123456789abcdef01234567"
        assertEquals(AutomaticSourceRetry.key("magnet:?xt=urn:btih:$hash&tr=one", "2"),
            AutomaticSourceRetry.key("magnet:?xt=urn%3Abtih%3A${hash.uppercase()}&tr=two", "2"))
        assertNotEquals(AutomaticSourceRetry.key("magnet:?xt=urn:btih:$hash", "2"),
            AutomaticSourceRetry.key("magnet:?xt=urn:btih:$hash", "3"))
    }

    @Test fun retryCountIsBounded() {
        assertEquals(3, AutomaticSourceRetry.MAX_ATTEMPTS)
    }
}
