// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class StreamingResolutionTest {
    @Test fun normalizesLabelsAcrossPlatforms() {
        assertEquals(2160, StreamingResolution.height("Movie 4K HDR"))
        assertEquals("4K", StreamingResolution.fromLabel("Movie 2160p"))
        assertEquals("8K", StreamingResolution.fromLabel("4320p"))
        assertEquals("2K", StreamingResolution.fromLabel("1440p"))
        assertEquals("1080p", StreamingResolution.fromLabel("Movie.1080p.WEB"))
        assertEquals("240p", StreamingResolution.fromLabel("240p"))
        assertEquals(1080, SourceSelectionPolicy.height("1080p H.264"))
        assertNull(StreamingResolution.height("Movie 2026"))
        assertNull(StreamingResolution.fromLabel(null))
    }

    @Test fun ordersBrowserCompatibilityByContainerAndCodec() {
        assertEquals(4, BrowserSourceCompatibility.rank("1080p MP4 H.264"))
        assertEquals(3, BrowserSourceCompatibility.rank("MP4"))
        assertEquals(2, BrowserSourceCompatibility.rank("x264"))
        assertEquals(0, BrowserSourceCompatibility.rank("MKV HEVC"))
        assertEquals(1, BrowserSourceCompatibility.rank(null))
    }
}
