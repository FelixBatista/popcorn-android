// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.providers.media
import org.junit.Assert.*
import org.junit.Test

class CinemetaProviderTest {
    @Test fun buildsCatalogPaths() {
        assertEquals("catalog/movie/top.json", CinemetaProvider.catalogPath(true, null))
        val filters = MediaProvider.Filters().apply { genre = "science-fiction"; page = 2 }
        assertEquals("catalog/series/top/genre=Sci-Fi&skip=50.json", CinemetaProvider.catalogPath(false, filters))
        filters.keywords = "two words"
        assertEquals("catalog/series/top/search=two%20words&skip=50.json", CinemetaProvider.catalogPath(false, filters))
        filters.keywords = null
        filters.genre = "all"
        filters.page = 1
        assertEquals("catalog/series/top.json", CinemetaProvider.catalogPath(false, filters))
    }
    @Test fun preservesCatalogGenreNames() {
        val filters = MediaProvider.Filters().apply { genre = "Reality-TV" }
        assertEquals("catalog/series/top/genre=Reality-TV.json", CinemetaProvider.catalogPath(false, filters))
    }
}
