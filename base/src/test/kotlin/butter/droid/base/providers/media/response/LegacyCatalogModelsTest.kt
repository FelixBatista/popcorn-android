package butter.droid.base.providers.media.response

import butter.droid.base.providers.media.response.models.movies.Movie
import butter.droid.base.providers.media.response.models.movies.Torrents
import butter.droid.base.providers.media.response.models.shows.ShowDetails
import com.fasterxml.jackson.databind.ObjectMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class LegacyCatalogModelsTest {
    private val mapper = ObjectMapper()

    @Test fun readsAndWritesCatalogFieldNames() {
        val movie = mapper.readValue(
            """{"_id":"a","imdb_id":"tt123","title":"Example","genres":["drama"],"images":{"poster":"poster"},"rating":{"percentage":87},"torrents":{"en":{"1080p":{"url":"https://example.test/t","seed":12,"peer":3}}}}""",
            Movie::class.java,
        )
        assertEquals("a", movie.getId())
        assertEquals("tt123", movie.getImdbId())
        assertEquals("poster", movie.getImages()?.getPoster())
        assertEquals(87, movie.getRating()?.getPercentage())
        val sources = mapper.treeToValue(movie.getTorrents(), Torrents::class.java)
        val quality = sources.getLanguages().getValue("en").getQualities().getValue("1080p")
        assertEquals(12, quality.getSeeds())
        assertEquals(3, quality.getPeers())
        val json = mapper.valueToTree<com.fasterxml.jackson.databind.JsonNode>(movie)
        assertEquals("tt123", json.path("imdb_id").asText())
        assertEquals("a", json.path("_id").asText())
        assertFalse(json.has("idValue"))
    }

    @Test fun toleratesLegacyEmptyTorrentsAndPartialDetails() {
        val movie = mapper.readValue("""{"title":"Example","torrents":[]}""", Movie::class.java)
        assertNull(movie.getTorrents())
        val show = mapper.readValue(
            """{"title":"Series","locale":{"title":"Série","synopsis":"Text"},"episodes":[{"season":1,"episode":2,"date_based":true}]}""",
            ShowDetails::class.java,
        )
        assertEquals("Série", show.getLocale()?.getTitle())
        val episode = show.getEpisodes()!!.single()
        assertEquals(2, episode.getEpisode())
        assertEquals(true, episode.isDateBased())
    }
}
