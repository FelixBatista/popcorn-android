// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.content.preferences

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DefaultQualityTest {
    @Test fun prefersRequestedQualityAndFallsBackToKnownQualities() {
        assertEquals("1080p", DefaultQuality.choose("1080p", listOf("480p", "1080p", "720p")))
        assertEquals("720p", DefaultQuality.choose("1080p", listOf("480p", "720p")))
        assertEquals("720p", DefaultQuality.choose("720P", listOf("720p")))
        assertNull(DefaultQuality.choose("1080p", listOf("Torrentio")))
        assertNull(DefaultQuality.choose("1080p", emptyList()))
    }

    @Test fun preservesRelativeOrderAndEverySource() {
        val sources = listOf("480p:1", "1080p:1", "720p:1", "1080p:2", "480p:2")
        val ordered = DefaultQuality.prioritize("1080p", sources) { it.substringBefore(':') }
        assertEquals(listOf("1080p:1", "1080p:2", "480p:1", "720p:1", "480p:2"), ordered)
    }
}
