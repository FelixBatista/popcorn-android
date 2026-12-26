package org.popcorntime.shared

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SourceSelectionOrderTest {
    private fun previousOrder(options: List<SourceOption>, environment: SourceEnvironment): List<SourceOption> {
        val remaining = options.toMutableList()
        val ordered = mutableListOf<SourceOption>()
        while (remaining.isNotEmpty()) {
            val best = SourceSelectionPolicy.recommend(remaining, environment)?.source ?: break
            ordered.add(best)
            remaining.remove(best)
        }
        return ordered + remaining
    }

    @Test fun ranksEligibleSourcesAndKeepsIncompatibleInputOrder() {
        val options = listOf(
            SourceOption("bad-codec", height = 1080, codec = "hevc"),
            SourceOption("tie", height = 720, seeds = 5, codec = "AVC", edition = "first"),
            SourceOption("bad-disk", sizeBytes = 1001),
            SourceOption("best", height = 1080, seeds = 10, codec = "avc"),
            SourceOption("tie", height = 720, seeds = 5, codec = "avc", edition = "second"),
            SourceOption("bad-rate", bitrateKbps = 6000),
            SourceOption("zero", height = 1080, seeds = 0, codec = "avc"),
            SourceOption("unknown"),
        )
        val environment = SourceEnvironment(
            screenHeight = 1080, preferredHeight = 1080, supportedCodecs = setOf("AVC"),
            maximumKbps = 5000, freeBytes = 1000,
        )
        val expected = listOf(3, 1, 4, 7, 6, 0, 2, 5).map(options::get)
        assertEquals(expected, SourceSelectionPolicy.order(options, environment))
        assertEquals(previousOrder(options, environment), SourceSelectionPolicy.order(options, environment))
        assertNull(SourceSelectionPolicy.recommend(listOf(options[0], options[2], options[5]), environment))
    }

    @Test fun matchesRepeatedRecommendationsAcrossVariedInputs() {
        val random = Random(24719)
        val environments = listOf(
            SourceEnvironment(),
            SourceEnvironment(1080, 1080, setOf("avc"), 3000, 5000, 1000, "pt-BR", "en"),
            SourceEnvironment(720, 2160, setOf("HEVC", "avc"), 800, 900, 200, "en-US", "pt-BR"),
            SourceEnvironment(supportedCodecs = emptySet(), maximumKbps = 1, freeBytes = 0),
        )
        repeat(200) { sample ->
            val options = List(random.nextInt(0, 31)) {
                SourceOption(
                    id = listOf("a", "b", "10", "2", "same").random(random),
                    height = listOf(null, 0, 720, 1080, 2160).random(random),
                    sizeBytes = listOf(null, 0L, 100L, 500L, 1001L).random(random),
                    durationMs = listOf(null, 0L, 1000L).random(random),
                    bitrateKbps = listOf(null, 0L, 400L, 6000L).random(random),
                    seeds = listOf(null, -1, 0, 1, 9).random(random),
                    codec = listOf(null, "AVC", "hevc", "av1").random(random),
                    audioLanguages = listOf(emptySet(), setOf("pt-PT"), setOf("en-US")).random(random),
                    subtitleLanguages = listOf(emptySet(), setOf("en"), setOf("pt_BR")).random(random),
                    edition = listOf(null, "theatrical", "extended").random(random),
                )
            }
            for (environment in environments) {
                assertEquals(previousOrder(options, environment), SourceSelectionPolicy.order(options, environment),
                    "sample $sample, environment $environment")
            }
        }
    }
}
