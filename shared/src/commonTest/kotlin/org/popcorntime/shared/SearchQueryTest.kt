package org.popcorntime.shared

import kotlin.test.Test
import kotlin.test.assertEquals

class SearchQueryTest {
    @Test fun normalizesOnlyTheSearchTerm() {
        val typed = "  Star  Wars "
        assertEquals("Star Wars", SearchQuery.normalize(typed))
        assertEquals("  Star  Wars ", typed)
    }

    @Test fun handlesUnicodeWhitespaceAndPreservesTitleCharacters() {
        assertEquals("Pokémon: O Filme", SearchQuery.normalize("\u00a0Pokémon:\tO\nFilme  "))
        assertEquals("", SearchQuery.normalize(" \t\n"))
    }
}
