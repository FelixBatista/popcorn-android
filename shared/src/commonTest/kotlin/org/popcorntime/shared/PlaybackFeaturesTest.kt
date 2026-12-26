// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.shared

import kotlin.test.*

class PlaybackFeaturesTest {
    @Test fun languagePrefersRegionThenBaseAndIgnoresDisabledTracks() {
        val tracks = listOf(-1 to "Disabled", 1 to "Portuguese (Portugal)", 2 to "Portuguese (Brazil)", 3 to "English")
        assertEquals(2, TrackLanguagePolicy.best("pt-BR", tracks))
        assertEquals(1, TrackLanguagePolicy.best("pt-PT", tracks))
        assertEquals(1, TrackLanguagePolicy.best("pt-BR", tracks.take(2)))
        assertEquals(3, TrackLanguagePolicy.best("en", tracks))
        assertNull(TrackLanguagePolicy.best("off", tracks))
        assertNull(TrackLanguagePolicy.best("de", tracks))
    }

    @Test fun episodesAreOrderedAndMarkersRequireMatchingSeekableEdition() {
        val episodes = listOf(Episode("s2", 2, 1, ""), Episode("special", 0, 1, ""),
            Episode("s1b", 1, 2, ""), Episode("s1a", 1, 1, ""))
        assertEquals("s1b", EpisodePlaybackPolicy.next(episodes, "s1a")?.id)
        assertEquals("s2", EpisodePlaybackPolicy.next(episodes, "s1b")?.id)
        assertNull(EpisodePlaybackPolicy.next(episodes, "missing"))
        assertNull(EpisodePlaybackPolicy.next(episodes, "special"))
        val marker = EpisodeMarker("intro", 100, 500, "cut-a")
        fun find(edition: String?, duration: Long?, seekable: Boolean, position: Long) =
            EpisodePlaybackPolicy.marker(listOf(marker), "intro", edition, position, duration, seekable)
        assertEquals(marker, find("cut-a", 1000, true, 300))
        assertNull(find("cut-b", 1000, true, 300))
        assertNull(find("cut-a", 400, true, 300))
        assertNull(find("cut-a", 1000, false, 300))
        assertNull(find("cut-a", null, true, 300))
        assertNull(find("cut-a", 1000, true, 500))
    }
}
