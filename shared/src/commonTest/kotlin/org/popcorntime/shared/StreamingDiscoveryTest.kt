package org.popcorntime.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StreamingDiscoveryTest {
    @Test fun recommendsCompatibleSourcesAndExplainsUnknowns() {
        val options = listOf(
            SourceOption("large", 2160, 1000, bitrateKbps = 9000, seeds = 100, codec = "hevc"),
            SourceOption("hd", 1080, 500, bitrateKbps = 3000, seeds = 8, codec = "avc"),
            SourceOption("small", 720, 300, bitrateKbps = 1000, seeds = 20, codec = "avc"),
        )
        val environment = SourceEnvironment(1080, 1080, setOf("avc"), 5000, freeBytes = 800)
        val recommendation = SourceSelectionPolicy.recommend(options, environment)!!
        assertEquals("small", recommendation.source.id)
        assertFalse(recommendation.uncertain)
        assertTrue("decoder" in recommendation.reasons)
        assertNull(SourceSelectionPolicy.recommend(options.take(1), environment))
        assertNull(SourceSelectionPolicy.recommend(listOf(SourceOption("unknown")), environment))
    }

    @Test fun respectsLimitsLanguagesAndStableTies() {
        val options = listOf(
            SourceOption("b", 720, 100, seeds = 20, audioLanguages = setOf("pt-PT")),
            SourceOption("a", 720, 100, seeds = 20, audioLanguages = setOf("pt-BR")),
            SourceOption("no-seeds", 720, 100, seeds = 0),
        )
        val env = SourceEnvironment(preferredHeight = 720, preferredAudio = "pt-BR")
        assertEquals("a", SourceSelectionPolicy.recommend(options, env)?.source?.id)
        assertEquals("a", SourceSelectionPolicy.recommend(options.reversed(), env)?.source?.id)
        assertEquals(8000L, SourceSelectionPolicy.bitrate(SourceOption("x", sizeBytes = 1_000_000, durationMs = 1000)))
        assertNull(SourceSelectionPolicy.recommend(listOf(SourceOption("x", bitrateKbps = 9000)),
            SourceEnvironment(maximumKbps = 5000)))
    }

    @Test fun preservesOnlyMatchingKnownTimelines() {
        val original = SourceOption("a", durationMs = 100_000, edition = "theatrical")
        assertTrue(SourceSelectionPolicy.canPreservePosition(original, original.copy(id = "b", durationMs = 101_000)))
        assertFalse(SourceSelectionPolicy.canPreservePosition(original, original.copy(edition = "extended")))
        assertFalse(SourceSelectionPolicy.canPreservePosition(original, original.copy(durationMs = null)))
    }

    @Test fun searchesMetadataAccentsTyposAndCombinedFilters() {
        val records = listOf(
            DiscoveryRecord("1", "Ação no Mar", listOf("Aventura"), listOf("José Silva"), listOf("Ana Costa"), "2024", "12"),
            DiscoveryRecord("2", "Cidade", listOf("Drama"), listOf("José Silva"), year = "2023", certification = "16"),
        )
        assertEquals(listOf("1"), CatalogDiscovery.search(records, "acao").map { it.id })
        assertEquals(listOf("1", "2"), CatalogDiscovery.search(records, "jose silva").map { it.id }.sorted())
        assertEquals(listOf("1"), CatalogDiscovery.search(records, "costs", DiscoveryFilter("aventura", "2024", "12")).map { it.id })
        assertTrue(CatalogDiscovery.search(records, "jose", DiscoveryFilter("drama", "2024")).isEmpty())
    }

    @Test fun recommendsByWatchedGenresAndExcludesWatched() {
        val records = listOf(DiscoveryRecord("1", "First", listOf("Drama")),
            DiscoveryRecord("2", "Action", listOf("Action")), DiscoveryRecord("3", "Second", listOf("Drama")))
        assertEquals("3", CatalogDiscovery.recommend(records, setOf("1")).first().id)
        assertEquals(listOf("2", "1", "3"), CatalogDiscovery.recommend(records, emptySet()).map { it.id })
    }

    @Test fun handlesDecomposedAccentsAndRegionalLanguageSeparators() {
        val record = DiscoveryRecord("1", "Ac\u0327a\u0303o", cast = listOf("Jose\u0301 Silva"))
        assertEquals(listOf(record), CatalogDiscovery.search(listOf(record), "ação jose"))
        val options = listOf(
            SourceOption("a", seeds = 20, audioLanguages = setOf("en")),
            SourceOption("b", seeds = 20, audioLanguages = setOf("pt_PT")),
        )
        assertEquals("b", SourceSelectionPolicy.recommend(options,
            SourceEnvironment(preferredAudio = "pt-BR"))?.source?.id)
    }

    @Test fun discoveryForNewProfilesIsStableAcrossCatalogOrder() {
        val records = listOf(DiscoveryRecord("2", "B"), DiscoveryRecord("1", "A"))
        assertEquals(CatalogDiscovery.recommend(records, emptySet()),
            CatalogDiscovery.recommend(records.reversed(), emptySet()))
    }
}
