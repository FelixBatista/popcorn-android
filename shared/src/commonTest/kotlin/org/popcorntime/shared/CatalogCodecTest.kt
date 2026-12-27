package org.popcorntime.shared

import kotlin.test.*

class CatalogCodecTest {
    @Test fun normalizesOnlyDeclaredOriginalLanguage() {
        val catalog = CatalogCodec.catalog("""{"metas":[
            {"id":"a","type":"movie","originalLanguage":"pt_BR"},
            {"id":"b","type":"movie","original_language":"eng"},
            {"id":"c","type":"movie","originalLanguage":"und","country":"Japan","languages":["ja"]},
            {"id":"d","type":"movie","originalLanguage":"invalid","original_language":"fr"},
            {"id":"e","type":"movie","originalLanguage":""}
        ]}""")
        assertEquals(listOf("pt-BR", "en", null, "fr", null), catalog.map { it.originalLanguage })
        assertEquals("pt-PT", CatalogCodec.details(
            """{"meta":{"id":"a","type":"movie","original_language":"pt-pt"}}""")?.originalLanguage)
        assertEquals(2, LanguageCodes.match("pt_BR", "pt-BR"))
        assertEquals(1, LanguageCodes.match("pt-PT", "pt-BR"))
        assertEquals(0, LanguageCodes.match("fr", "pt-BR"))
        listOf("", "und", "unknown", "null", "xx", "pt-XX", "en-not-a-code").forEach {
            assertNull(LanguageCodes.normalize(it), it)
        }
    }

    @Test fun preservesValidatedStreamSignalsFromBothLocations() {
        val hash = "0123456789abcdef0123456789abcdef01234567"
        val stream = CatalogCodec.streams("""{"streams":[{
            "infoHash":"$hash", "title":"Video", "seeds":0, "sizeBytes":123456,
            "audioLanguages":["fr", "und", false], "subtitleLanguages":["es"],
            "durationMs":120000, "bitrateKbps":800,
            "behaviorHints":{"filename":"private/folder/Film.mkv","audioLanguages":["pt_BR","pt-PT","fra"],
                "subtitleLanguages":[{"lang":"eng"}],"videoSize":999999}
        }]}""").single()
        assertEquals(0, stream.seeds)
        assertEquals(123456L, stream.sizeBytes)
        assertEquals(120000L, stream.durationMs)
        assertEquals(800L, stream.bitrateKbps)
        assertEquals("Film.mkv", stream.filename)
        assertEquals(setOf("pt-BR", "pt-PT", "fr"), stream.audioLanguages)
        assertEquals(setOf("en", "es"), stream.subtitleLanguages)
        val invalid = CatalogCodec.streams("""{"streams":[{
            "infoHash":"$hash", "seeds":-1, "sizeBytes":"1.5", "durationMs":"999999999999999999999",
            "bitrateKbps":false, "behaviorHints":{"audioLanguages":["und","US",null]}
        }]}""").single()
        assertNull(invalid.seeds)
        assertNull(invalid.sizeBytes)
        assertNull(invalid.durationMs)
        assertNull(invalid.bitrateKbps)
        assertTrue(invalid.audioLanguages.isEmpty())
    }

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
