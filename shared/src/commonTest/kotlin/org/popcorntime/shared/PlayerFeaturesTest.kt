// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PlayerFeaturesTest {
    @Test fun regionalTracksAndFallbacks() {
        val names = listOf("Track 1 - Portuguese", "Track 2 - Português (Portugal)", "Track 3 - pt-BR", "English")
        assertEquals(2, TrackLanguage.preferred(names, "pt-BR"))
        assertEquals(1, TrackLanguage.preferred(names, "pt-PT"))
        assertEquals(0, TrackLanguage.preferred(names.take(1), "pt-BR"))
        assertEquals(3, TrackLanguage.preferred(names, "eng"))
        assertNull(TrackLanguage.preferred(names, "unknown"))
    }

    @Test fun episodesCrossSeasonsAndAvoidSpecials() {
        val episodes = listOf(EpisodeNumber(0, 3), EpisodeNumber(2, 1), EpisodeNumber(1, 2), EpisodeNumber(1, 1))
        assertEquals(EpisodeNumber(1, 2), EpisodeSequence.next(EpisodeNumber(1, 1), episodes))
        assertEquals(EpisodeNumber(2, 1), EpisodeSequence.next(EpisodeNumber(1, 2), episodes))
        assertNull(EpisodeSequence.next(EpisodeNumber(2, 1), episodes))
    }

    @Test fun markersRequireMatchingEditionAndSeekableRange() {
        val marker = PlaybackMarker(MarkerKind.INTRO, 1000, 5000, "edition")
        assertEquals(5000L, marker.target(1000, 10000, "edition", true))
        assertNull(marker.target(5000, 10000, "edition", true))
        assertNull(marker.target(1000, 10000, "other", true))
        assertNull(marker.target(1000, 4000, "edition", true))
        assertNull(marker.target(1000, 10000, "edition", false))
    }
}
