package org.popcorntime.web

import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import org.popcorntime.shared.CatalogCodec
import org.popcorntime.shared.TitleType

class ProvidersTest {
    private val hash = "0123456789abcdef0123456789abcdef01234567"

    @Test fun recognizesOnlyDeclaredAudioAndSeparatesFlagHints() {
        val explicit = labelEvidence("Film 1080p\nMulti Audio / 🇬🇧 / 🇫🇷 | Subs: 🇩🇪\n🇬🇧 / 🇮🇹")
        assertEquals(setOf("en-GB", "fr"), explicit.audio)
        assertEquals(setOf("de"), explicit.subtitles)
        assertTrue(explicit.hints.isEmpty()) // The flags following Subs remain in that section.
        val regions = labelEvidence("Audio: pt_BR / European Portuguese / English | Subtitles: French")
        assertEquals(setOf("pt-BR", "pt-PT", "en"), regions.audio)
        assertEquals(setOf("fr"), regions.subtitles)
        val weak = labelEvidence("Film 2024\n🇬🇧 / 🇮🇹\n👤 600 💾 18.36 GB")
        assertTrue(weak.audio.isEmpty())
        assertEquals(setOf("en-GB", "it"), weak.hints)
        assertEquals(600, weak.seeds)
        listOf(
            "English 1080p MULTI DUAL", "Eng.Sub / 🇬🇧", "SUBS: 🇫🇷 / 🇮🇹",
            "LEG: 🇧🇷", "Subtitles:\n🇬🇧 / 🇮🇹", "Audio: 🇬🇧 / 🇫🇷 SUBS",
            "Audio: BR / US", "🇬🇧 🇫🇷 subtitles", "SUBS: Audio: English",
            "Audio: 🇨🇦 / 🇨🇭",
        ).forEach { label ->
            val parsed = labelEvidence(label)
            assertTrue(label, parsed.audio.isEmpty())
            assertTrue(label, parsed.hints.isEmpty())
        }
    }

    @Test fun seedMarkersNeverReadResolutionYearOrSize() {
        mapOf(
            "👤 0 💾 18.36 GB" to 0, "Seeds: 23" to 23, "7 seeders" to 7,
            "1080p 2024 18.36 GB" to null, "👤 -2" to null, "👤 1.2k" to null,
            "👤 1,000" to null, "👤 600/900" to null, "Seeds: 12 | 👤 14" to null,
            "Seeds: 999999999999999999999" to null,
        ).forEach { (label, expected) -> assertEquals(label, expected, labelEvidence(label).seeds) }
    }

    @Test fun structuredAudioAndSeedsWinWithoutAddingInferredLanguages() {
        val stream = CatalogCodec.streams("""{"streams":[{
            "infoHash":"$hash", "title":"Audio: French\n🇮🇹\n👤 600",
            "seeds":0, "sizeBytes":1234, "durationMs":9000, "bitrateKbps":100,
            "behaviorHints":{"audioLanguages":["pt_BR"],"subtitleLanguages":["eng"]}
        }]}""").single().playable()!!
        assertEquals(setOf("pt-BR"), stream.audioLanguages)
        assertEquals("structured", stream.audioEvidence)
        assertEquals(setOf("it"), stream.languageHints)
        assertEquals(setOf("en"), stream.subtitleLanguages)
        assertEquals(0, stream.seeds)
        assertEquals(1234L, stream.sizeBytes)
        assertEquals(9000L, stream.durationMs)
        assertEquals(100L, stream.bitrateKbps)
        val prefix = "x".repeat(1100)
        val explicit = CatalogCodec.streams("""{"streams":[{
            "infoHash":"$hash","title":"$prefix\nAudio: pt-PT\n👤 5"
        }]}""").single().playable()!!
        assertEquals("explicit", explicit.audioEvidence)
        assertEquals(setOf("pt-PT"), explicit.audioLanguages)
        assertEquals(5, explicit.seeds)
    }

    @Test fun fixturesPreserveStructuredAndTextSignalsForFilesAndTorrents() {
        val dir = Files.createTempDirectory("popcorn-provider-test")
        try {
            Files.writeString(dir.resolve("video.mp4"), "fixture")
            Files.writeString(dir.resolve("video.torrent"), "fixture")
            val catalog = dir.resolve("catalog.json")
            Files.writeString(catalog, """{
                "catalog":{"movie":{"metas":[{"id":"test","type":"movie","originalLanguage":"pt_BR"}]}},
                "details":{"movie:test":{"meta":{"id":"test","type":"movie","original_language":"ja"}}},
                "streams":{"movie:test":{"streams":[
                    {"fixtureFile":"video.mp4","title":"Video","seeds":0,
                     "behaviorHints":{"audioLanguages":["pt-BR"],"durationMs":1234}},
                    {"fixtureTorrent":"video.torrent","title":"Audio: en\n👤 9","sizeBytes":4321}
                ]}}
            }""")
            val provider = FixtureProvider(catalog)
            assertEquals("pt-BR", provider.catalog(TitleType.MOVIE, "", 1).single().originalLanguage)
            assertEquals("ja", provider.details(TitleType.MOVIE, "test")?.originalLanguage)
            val streams = provider.streams(TitleType.MOVIE, "test")
            assertEquals(setOf("pt-BR"), streams[0].audioLanguages)
            assertEquals("structured", streams[0].audioEvidence)
            assertEquals(0, streams[0].seeds)
            assertEquals(1234L, streams[0].durationMs)
            assertEquals(setOf("en"), streams[1].audioLanguages)
            assertEquals("explicit", streams[1].audioEvidence)
            assertEquals(9, streams[1].seeds)
            assertEquals(4321L, streams[1].sizeBytes)
            assertNotNull(streams[0].fixtureFile)
            assertNotNull(streams[1].fixtureTorrent)
        } finally {
            Files.deleteIfExists(dir.resolve("catalog.json"))
            Files.deleteIfExists(dir.resolve("video.mp4"))
            Files.deleteIfExists(dir.resolve("video.torrent"))
            Files.deleteIfExists(dir)
        }
    }

    @Test fun deduplicatesComplementaryMetadataAndRanksByStableIdentity() {
        fun source(hex: String, seeds: Int? = null) =
            PlayableSource("Video", magnet = "magnet:?xt=urn:btih:$hex", seeds = seeds)
        val first = source(hash, 0).copy(audioEvidence = "explicit", audioLanguages = setOf("fr"))
        val same = source(hash, 12).copy(audioEvidence = "structured", audioLanguages = setOf("pt-BR"),
            durationMs = 1000)
        val other = source("f".repeat(40), 12)
        val unknown = source("e".repeat(40))
        val zero = source("d".repeat(40), 0)
        val input = listOf(first, other, same, unknown, zero)
        val prepared = prepareSources(input)
        assertEquals(4, prepared.size)
        assertEquals(listOf(hash, "f".repeat(40), "d".repeat(40), "e".repeat(40)),
            prepared.map { it.first.magnet!!.substringAfterLast(':') })
        val merged = prepared.first().first
        assertEquals(12, merged.seeds)
        assertEquals("structured", merged.audioEvidence)
        assertEquals(setOf("pt-BR"), merged.audioLanguages)
        assertEquals(1000L, merged.durationMs)
        val ranks = prepared.associate { it.first.torrentIdentity() to it.second }
        assertEquals(ranks, prepareSources(input.reversed()).associate { it.first.torrentIdentity() to it.second })
        assertEquals(0, ranks[merged.torrentIdentity()])
        assertEquals(2, ranks[zero.torrentIdentity()])
    }

    @Test fun keepsCandidatesBeyondTwoHundredAndNeverExposesPrivateLocations() {
        val input = (1..301).map { index ->
            val hex = index.toString(16).padStart(40, '0')
            PlayableSource("Video $index", magnet = "magnet:?xt=urn:btih:$hex", seeds = index)
        }
        val prepared = prepareSources(input)
        assertEquals(301, prepared.size)
        assertEquals(0, prepared.first().second)
        assertEquals((301 downTo 1).toList(), prepared.map { it.first.seeds })
        val clean = publicSourceText("Film /home/user/private.mkv magnet:?xt=urn:btih:$hash https://tracker.example/announce $hash", 1000)
        assertFalse(clean.contains("/home/"))
        assertFalse(clean.contains("magnet:"))
        assertFalse(clean.contains("tracker.example"))
        assertFalse(clean.contains(hash))
    }

    @Test fun responseLimitRetainsTheSameBestSourcesWhenProviderOrderChanges() {
        val input = (1..1100).map { index ->
            val hex = index.toString(16).padStart(40, '0')
            PlayableSource("Video $index", magnet = "magnet:?xt=urn:btih:$hex", seeds = index)
        }
        fun identities(sources: List<PlayableSource>) = prepareSources(sources)
            .associate { it.first.torrentIdentity() to it.second }
        val forward = identities(input)
        assertEquals(1024, forward.size)
        assertEquals(forward, identities(input.reversed()))
        assertEquals(0, forward[input.last().torrentIdentity()])
        assertFalse(forward.containsKey(input.first().torrentIdentity()))
    }

    @Test fun providerBudgetNeverDropsHighlySeededSourcesAtTheEnd() {
        val input = (1..2100).map { index ->
            val hash = index.toString(16).padStart(40, '0')
            PlayableSource("Video $index", magnet = "magnet:?xt=urn:btih:$hash", seeds = index)
        }
        val prepared = prepareSources(input)
        assertEquals(1024, prepared.size)
        assertEquals((2100 downTo 1077).toList(), prepared.map { it.first.seeds })
        assertEquals(prepared.map { it.first.seeds }, prepareSources(input.reversed()).map { it.first.seeds })
    }

    @Test fun responseLimitRetainsOtherResolutionsAndDeclaredAudio() {
        val common = (1..2100).map { index ->
            val hash = index.toString(16).padStart(40, '0')
            PlayableSource("1080p", magnet = "magnet:?xt=urn:btih:$hash", seeds = index,
                audioLanguages = setOf("en"), audioEvidence = "structured")
        }
        val preferred = PlayableSource("1080p", magnet = "magnet:?xt=urn:btih:${"a".repeat(40)}",
            seeds = 20, audioLanguages = setOf("pt-BR"), audioEvidence = "structured")
        val lower = PlayableSource("720p", magnet = "magnet:?xt=urn:btih:${"b".repeat(40)}", seeds = 20)
        val selected = prepareSources(common + listOf(preferred, lower)).map { it.first }
        assertEquals(1024, selected.size)
        assertTrue(preferred in selected)
        assertTrue(lower in selected)
        assertEquals(selected, prepareSources((common + listOf(preferred, lower)).reversed()).map { it.first })
    }

    @Test fun dnsBudgetIsSharedAcrossSourcesInAResponse() {
        val calls = mutableListOf<String>()
        val normalizer = TrackerNormalizer(resolver = { host ->
            calls.add(host)
            listOf(InetAddress.getByName("8.8.8.8"))
        })
        val budget = TrackerLookupBudget(1)
        val a = normalizer.normalize(magnet("udp://one.example:80/a"), budget)!!
        val b = normalizer.normalize(magnet("udp://two.example:80/a"), budget)!!
        val cached = normalizer.normalize(magnet("udp://one.example:80/b"), budget)!!
        assertEquals(listOf("one.example"), calls)
        assertEquals(1, a.trackersAccepted)
        assertEquals(1, b.discarded[TrackerDiscard.DNS_BUDGET])
        assertEquals(1, cached.trackersAccepted)
    }

    @Test fun magnetRequiresValidHashAndDropsUnsafeParameters() {
        assertNull(normalizeMagnet("file:///etc/passwd"))
        assertNull(normalizeMagnet("magnet:?xt=urn:btih:invalid"))
        val normalized = normalizeMagnet("magnet:?xt=urn:btih:$hash&xs=http%3A%2F%2F127.0.0.1%2Fsecret&as=file%3A%2F%2F%2Ftmp%2Fx")!!
        assertEquals("magnet:?xt=urn:btih:$hash", normalized)
    }

    @Test fun trackersMustHavePublicPinnedAddresses() {
        val raw = "magnet:?xt=urn:btih:$hash" +
            "&tr=udp%3A%2F%2F127.0.0.1%3A80%2Fannounce" +
            "&tr=udp%3A%2F%2F100.64.0.1%3A80%2Fannounce" +
            "&tr=udp%3A%2F%2F8.8.8.8%3A6969%2Fannounce"
        val normalized = URLDecoder.decode(normalizeMagnet(raw)!!, StandardCharsets.UTF_8)
        assertFalse(normalized.contains("127.0.0.1"))
        assertFalse(normalized.contains("100.64.0.1"))
        assertTrue(normalized.contains("udp://8.8.8.8:6969/announce"))
    }

    @Test fun rejectsSpecialNetworks() {
        listOf("127.0.0.1", "10.1.2.3", "100.100.1.1", "169.254.169.254", "172.16.0.1",
            "192.168.1.1", "198.18.0.1", "192.0.2.1", "203.0.113.1", "224.0.0.1",
            "::1", "fd00::1", "fe80::1", "2001:db8::1", "2002:7f00:1::1").forEach {
            assertFalse(it, isPublicAddress(InetAddress.getByName(it)))
        }
        listOf("8.8.8.8", "2606:4700:4700::1111").forEach {
            assertTrue(it, isPublicAddress(InetAddress.getByName(it)))
        }
    }

    private fun magnet(vararg trackers: String): String =
        "magnet:?xt=urn:btih:$hash" + trackers.joinToString("") {
            "&tr=" + java.net.URLEncoder.encode(it, StandardCharsets.UTF_8)
        }

    @Test fun filtersAndDeduplicatesBeforeApplyingTheTrackerLimit() {
        val normalizer = TrackerNormalizer(resolver = { error("Unexpected DNS lookup") })
        val invalid = (1..15).map { "udp://127.0.0.$it:6969/announce" }
        val public = (1..14).map { "udp://8.8.4.$it:6969/announce" }
        val report = normalizer.normalize(magnet(*(invalid + public + public.first()).toTypedArray()))!!
        assertEquals(12, report.trackersAccepted)
        assertEquals(15, report.discarded[TrackerDiscard.NON_PUBLIC])
        assertEquals(2, report.discarded[TrackerDiscard.LIMIT])
        assertEquals(1, report.discarded[TrackerDiscard.DUPLICATE])
        assertTrue(URLDecoder.decode(report.magnet, StandardCharsets.UTF_8).contains("udp://8.8.4.12:6969/announce"))
    }

    @Test fun validatesEveryDnsAnswerAndBoundsAndCachesLookups() {
        val calls = mutableListOf<String>()
        val clock = java.util.concurrent.atomic.AtomicLong()
        val normalizer = TrackerNormalizer(
            resolver = { host ->
                calls.add(host)
                when (host) {
                    "mixed.example" -> listOf(InetAddress.getByName("8.8.8.8"), InetAddress.getByName("10.0.0.1"))
                    else -> listOf(InetAddress.getByName("8.8.4.4"))
                }
            },
            nanoTime = clock::get,
            dnsBudget = 2,
        )
        val input = magnet("udp://mixed.example:80/a", "udp://good.example:80/a",
            "udp://good.example:80/b", "udp://later.example:80/a", "https://good.example/a",
            "http://good.example/a", "http://1.1.1.1/a")
        val first = normalizer.normalize(input)!!
        assertEquals(listOf("mixed.example", "good.example"), calls)
        assertEquals(3, first.trackersAccepted)
        assertEquals(1, first.discarded[TrackerDiscard.NON_PUBLIC])
        assertEquals(1, first.discarded[TrackerDiscard.DNS_BUDGET])
        assertEquals(2, first.discarded[TrackerDiscard.HTTP_HOSTNAME])
        normalizer.normalize(input)
        assertEquals(3, calls.size) // The cached answers leave the budget available for later.example.
        clock.set(java.util.concurrent.TimeUnit.SECONDS.toNanos(61))
        normalizer.normalize(magnet("udp://good.example:80/a"))
        assertEquals(4, calls.size)
        assertTrue(URLDecoder.decode(first.magnet, StandardCharsets.UTF_8).contains("udp://8.8.4.4:80/a"))
    }

    @Test fun trackerHttpRequiresAnAlreadyNumericPublicDestination() {
        val normalizer = TrackerNormalizer(resolver = { error("Hostname must not be resolved") })
        val report = normalizer.normalize(magnet("https://tracker.example/announce",
            "http://tracker.example/announce", "https://1.1.1.1/announce",
            "http://8.8.8.8/announce", "udp://[::1]:80/announce"))!!
        assertEquals(2, report.trackersAccepted)
        assertEquals(2, report.discarded[TrackerDiscard.HTTP_HOSTNAME])
        assertEquals(1, report.discarded[TrackerDiscard.NON_PUBLIC])
    }

    @Test fun sameHashAndFileUseTheSameOpaqueHandle() {
        val zeroHex = "0".repeat(40)
        val zeroBase32 = "A".repeat(32)
        val a = PlayableSource("first", 2, normalizeMagnet("magnet:?xt=urn:btih:$zeroHex"))
        val b = PlayableSource("second", 2, normalizeMagnet("magnet:?xt=urn:btih:$zeroBase32"))
        val registry = SourceRegistry()
        assertEquals(registry.add(a), registry.add(b))
        assertNotEquals(registry.add(a), registry.add(b.copy(fileIndex = 3)))
        val source = org.popcorntime.shared.StreamSource(
            "magnet:?xt=urn:btih:$zeroHex", "test", seeds = 17)
        assertEquals(17, source.playable()!!.seeds)
    }

    @Test fun remoteTrackerFallbackIsExplicitAndStillPinsOnlyPublicAddresses() {
        val calls = mutableListOf<String>()
        val normalizer = TrackerNormalizer(resolver = { host ->
            calls.add(host)
            when (host) {
                "open.stealth.si" -> listOf(InetAddress.getByName("8.8.8.8"))
                "tracker.torrent.eu.org" -> listOf(InetAddress.getByName("1.1.1.1"), InetAddress.getByName("127.0.0.1"))
                "tracker.opentrackr.org" -> listOf(InetAddress.getByName("8.8.4.4"))
                else -> error("Unexpected DNS lookup")
            }
        })
        val source = org.popcorntime.shared.StreamSource("magnet:?xt=urn:btih:$hash", "remote", seeds = 7)
        val without = source.playable(normalizer = normalizer)!!
        assertFalse(without.magnet!!.contains("&tr="))
        assertTrue(calls.isEmpty())
        val with = source.playable(usePublicTrackers = true, normalizer = normalizer)!!
        assertEquals(7, with.seeds)
        val decoded = URLDecoder.decode(with.magnet!!, StandardCharsets.UTF_8)
        assertTrue(decoded.contains("udp://8.8.8.8:80/announce"))
        assertTrue(decoded.contains("udp://8.8.4.4:1337/announce"))
        assertFalse(decoded.contains("1.1.1.1"))
        assertEquals(3, calls.size)
        assertFalse(publicTrackersEnabled("off"))
        assertFalse(publicTrackersEnabled(" OFF "))
        assertTrue(publicTrackersEnabled(null))
    }

    @Test fun publicFallbackNeverChangesAnExplicitTrackerOrManualMagnet() {
        var lookups = 0
        val normalizer = TrackerNormalizer(resolver = { lookups++; emptyList() })
        val supplied = org.popcorntime.shared.StreamSource(
            magnet("udp://8.8.8.8:6969/announce"), "remote")
        val rejected = org.popcorntime.shared.StreamSource(
            magnet("udp://127.0.0.1:6969/announce"), "remote")
        assertEquals(normalizer.normalize(supplied.location)!!.magnet,
            supplied.playable(usePublicTrackers = true, normalizer = normalizer)!!.magnet)
        assertEquals(normalizer.normalize(rejected.location)!!.magnet,
            rejected.playable(usePublicTrackers = true, normalizer = normalizer)!!.magnet)
        assertEquals("magnet:?xt=urn:btih:$hash", normalizeMagnet("magnet:?xt=urn:btih:$hash"))
        assertEquals("magnet:?xt=urn:btih:$hash",
            org.popcorntime.shared.StreamSource("magnet:?xt=urn:btih:$hash", "fixture")
                .playable(normalizer = normalizer)!!.magnet)
        assertEquals(0, lookups)
    }
}
