package org.popcorntime.shared

import kotlin.test.*

class CatalogCodecTest {
    @Test fun parsesCatalogAndEpisodes() {
        val catalog = CatalogCodec.catalog("""{"metas":[{"imdb_id":"tt123","type":"series","name":"Show","year":"2024"},{"id":"tt456","type":"movie","name":"Film"},{"name":"Invalid"}]}""")
        assertEquals(2, catalog.size)
        assertEquals("tt123", catalog.first().id)
        assertEquals("2024", catalog.first().year)
        val details = CatalogCodec.details("""{"meta":{"id":"tt123","type":"series","name":"Show","videos":[{"id":"tt123:2:1","season":2,"number":1,"name":"First"},{"id":"tt123:1:2","season":1,"episode":2,"title":"Second"}]}}""")!!
        assertEquals(listOf(1, 2), details.episodes.map { it.season })
        assertEquals("First", details.episodes.last().title)
    }

    @Test fun buildsMagnetsAndSkipsInvalidSources() {
        val hash = "0123456789012345678901234567890123456789"
        val magnet = CatalogCodec.magnet(hash, "A + B.mkv", null, arrayOf("tracker:https://example.org/a?x=1", "other"))
        assertTrue(magnet.contains("dn=A%20%2B%20B.mkv"))
        assertTrue(magnet.contains("tr=https%3A%2F%2Fexample.org%2Fa%3Fx%3D1"))
        assertFailsWith<IllegalArgumentException> { CatalogCodec.magnet("bad", null, null, emptyArray()) }
        val streams = CatalogCodec.streams("""{"streams":[{"infoHash":"bad"},{"infoHash":"$hash","fileIdx":2,"title":"HD"}]}""")
        assertEquals(1, streams.size)
        assertEquals(2, streams.single().fileIndex)
    }

    @Test fun preservesProviderFilenameSeparatelyFromDisplayLabel() {
        val hash = "0123456789012345678901234567890123456789"
        val stream = CatalogCodec.streams("""{"streams":[{"infoHash":"$hash","title":"1080p","behaviorHints":{"filename":"folder/Film.1080p.x264.AAC.mp4"}}]}""").single()
        assertEquals("1080p", stream.label)
        assertEquals("Film.1080p.x264.AAC.mp4", stream.filename)
        assertNull(CatalogCodec.streams("""{"streams":[{"infoHash":"$hash"}]}""").single().filename)
    }
}
