package org.popcorntime.shared

import kotlin.test.Test
import kotlin.test.assertEquals

class CatalogPathsTest {
    @Test fun buildsPaths() {
        assertEquals("catalog/movie/top.json", CatalogPaths.catalog(true, null, null, null))
        assertEquals("catalog/series/top/genre=Sci-Fi&skip=50.json",
            CatalogPaths.catalog(false, null, "science-fiction", 2))
        assertEquals("catalog/series/top/search=two%20words&skip=50.json",
            CatalogPaths.catalog(false, "two words", "Drama", 2))
        assertEquals("%C3%A7%2F%2B", CatalogPaths.encode("ç/+"))
    }
}
