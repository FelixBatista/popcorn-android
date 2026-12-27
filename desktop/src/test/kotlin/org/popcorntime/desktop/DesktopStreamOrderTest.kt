// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.desktop

import org.junit.Assert.assertEquals
import org.junit.Test
import org.popcorntime.shared.StreamSource

class DesktopStreamOrderTest {
    @Test fun ordersAllResolutionsAndLanguagesByKnownSeedCount() {
        val low = StreamSource("magnet:?xt=urn:btih:" + "a".repeat(40), "2160p", seeds = 4,
            audioLanguages = setOf("pt"))
        val high = StreamSource("magnet:?xt=urn:btih:" + "b".repeat(40), "1080p", seeds = 64,
            audioLanguages = setOf("fr"))
        val unknown = StreamSource("magnet:?xt=urn:btih:" + "c".repeat(40), "720p")
        val zero = StreamSource("magnet:?xt=urn:btih:" + "d".repeat(40), "480p", seeds = 0)
        assertEquals(listOf(high, low, zero, unknown), DesktopStreamOrder.order(listOf(unknown, low, zero, high)))
    }

    @Test fun deduplicatesTorrentAndFileWithoutAddingSeedCounts() {
        val hash = "a".repeat(40)
        val first = StreamSource("magnet:?xt=urn:btih:$hash&tr=one", "1080p", fileIndex = 0, seeds = 19)
        val duplicate = StreamSource("magnet:?xt=urn:btih:$hash&tr=two", "1080p", fileIndex = 0, seeds = 20)
        val otherFile = StreamSource("magnet:?xt=urn:btih:$hash", "720p", fileIndex = 1, seeds = 3)
        assertEquals(listOf(duplicate, otherFile), DesktopStreamOrder.order(listOf(first, otherFile, duplicate)))
    }
}
