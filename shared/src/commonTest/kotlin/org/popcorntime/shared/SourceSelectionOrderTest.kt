package org.popcorntime.shared

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SourceSelectionOrderTest {
    @Test fun listShowsHighestSeederCountFirstEvenForIncompatibleSources() {
        val options = listOf(
            SourceOption("bad-codec", height = 1080, seeds = 100, codec = "hevc"),
            SourceOption("preferred", height = 720, seeds = 20, codec = "AVC", audioLanguages = setOf("pt-BR")),
            SourceOption("bad-disk", sizeBytes = 1001, seeds = 90),
            SourceOption("best", height = 1080, seeds = 30, codec = "avc"),
            SourceOption("bad-rate", bitrateKbps = 6000, seeds = 80),
            SourceOption("zero", height = 1080, seeds = 0, codec = "avc"),
            SourceOption("unknown"),
        )
        val environment = SourceEnvironment(
            screenHeight = 1080, preferredHeight = 1080, supportedCodecs = setOf("AVC"),
            maximumKbps = 5000, freeBytes = 1000, preferredAudio = "pt-BR",
        )
        val expected = listOf(0, 2, 4, 3, 1, 5, 6).map(options::get)
        assertEquals(expected, SourceSelectionPolicy.order(options, environment))
        assertEquals("best", SourceSelectionPolicy.recommend(options, environment)?.source?.id)
        assertNull(SourceSelectionPolicy.recommend(options.take(1), environment))
    }

    @Test fun arbitraryInputAlwaysOrdersKnownCountsBeforeZeroAndUnknown() {
        val random = Random(24719)
        val environment = SourceEnvironment(preferredAudio = "pt-BR")
        repeat(200) { sample ->
            val options = List(random.nextInt(0, 31)) { index ->
                SourceOption(
                    id = "$sample-$index",
                    height = listOf(null, 720, 1080, 2160).random(random),
                    seeds = listOf(null, -1, 0, 1, 19, 20, 90).random(random),
                    audioLanguages = listOf(emptySet(), setOf("pt-PT"), setOf("en-US")).random(random),
                )
            }
            val order = SourceSelectionPolicy.order(options, environment)
            val counts = order.map(SourceSelectionPolicy::seedCount)
            assertEquals(counts.sortedDescending(), counts)
            assertEquals(order, SourceSelectionPolicy.order(options.reversed(), environment))
            val recommendation = SourceSelectionPolicy.recommend(options, environment)
            if (counts.firstOrNull()?.let { it >= SourceSelectionPolicy.MINIMUM_AUTOMATIC_SEEDERS } == true) {
                assertEquals(order.first(), recommendation?.source)
            } else assertNull(recommendation)
        }
    }

    @Test fun languageBreaksTiesWithoutEliminatingOtherLanguages() {
        val preferred = SourceOption("pt", seeds = 20, audioLanguages = setOf("pt-BR"))
        val other = SourceOption("fr", seeds = 913, audioLanguages = setOf("fr"))
        val tie = SourceOption("en", seeds = 20, audioLanguages = setOf("en"))
        val environment = SourceEnvironment(preferredAudio = "pt-BR")
        assertEquals(listOf(other, preferred, tie), SourceSelectionPolicy.order(listOf(tie, preferred, other), environment))
        assertEquals(other, SourceSelectionPolicy.recommend(listOf(preferred, other), environment)?.source)
        assertTrue(SourceSelectionPolicy.recommend(listOf(SourceOption("unknown")), environment) == null)
    }
}
