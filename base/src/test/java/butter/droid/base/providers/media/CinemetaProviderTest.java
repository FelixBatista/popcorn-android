package butter.droid.base.providers.media;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class CinemetaProviderTest {
    @Test public void buildsCatalogPaths() {
        assertEquals("catalog/movie/top.json", CinemetaProvider.catalogPath(true, null));
        MediaProvider.Filters filters = new MediaProvider.Filters();
        filters.setGenre("science-fiction");
        filters.setPage(2);
        assertEquals("catalog/series/top/genre=Sci-Fi&skip=50.json", CinemetaProvider.catalogPath(false, filters));
        filters.setKeywords("two words");
        assertEquals("catalog/series/top/search=two%20words&skip=50.json", CinemetaProvider.catalogPath(false, filters));
        filters.setKeywords(null);
        filters.setGenre("all");
        filters.setPage(1);
        assertEquals("catalog/series/top.json", CinemetaProvider.catalogPath(false, filters));
    }

    @Test public void preservesCatalogGenreNames() {
        MediaProvider.Filters filters = new MediaProvider.Filters();
        filters.setGenre("Reality-TV");
        assertEquals("catalog/series/top/genre=Reality-TV.json", CinemetaProvider.catalogPath(false, filters));
    }
}
