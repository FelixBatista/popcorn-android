// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AdaptivePlaybackTest {
    private val mib = 1024L * 1024
    private val reserve = StorageReserve.MIN_FREE_BYTES
    private val profile = AdaptiveProfile(
        screenHeight = 1440,
        bandwidthKbps = 48_000,
        ramMb = 4096,
        freeBytes = reserve + 10_000 * mib,
        supportedCodecs = setOf("avc", "hevc", "vp9", "av1"),
        preferredAudio = "pt-BR",
        originalLanguage = "ja",
    )

    private fun source(id: String, height: Int, seeds: Int?, audio: String? = "pt-BR") =
        SourceOption(id, height = height, seeds = seeds, codec = "avc",
            audioLanguages = audio?.let { setOf(it) } ?: emptySet())

    private fun decide(vararg options: SourceOption, p: AdaptiveProfile = profile) =
        AdaptivePlayback.decide(options.toList(), p)

    @Test fun computesCeilingWithOneThirtyPercentMargin() {
        assertEquals(1440, AdaptivePlayback.ceiling(profile))
        assertEquals(2160, AdaptivePlayback.ceiling(profile.copy(screenHeight = 2160)))
        assertEquals(1440, AdaptivePlayback.ceiling(profile.copy(screenHeight = 2160, bandwidthKbps = 45_713)))
        assertEquals(2160, AdaptivePlayback.ceiling(profile.copy(screenHeight = 2160, bandwidthKbps = 45_715)))
        assertEquals(720, AdaptivePlayback.ceiling(AdaptiveProfile()))
        assertEquals(480, AdaptivePlayback.ceiling(AdaptiveProfile(screenHeight = 480)))
        assertEquals(0, AdaptivePlayback.ceiling(profile.copy(bandwidthKbps = 0)))
        assertEquals(0, AdaptivePlayback.ceiling(profile.copy(screenHeight = 300)))
    }

    @Test fun respectsMemoryAndCacheInAdditionToNetworkAndScreen() {
        assertEquals(1080, AdaptivePlayback.ceiling(profile.copy(ramMb = 2048)))
        assertEquals(480, AdaptivePlayback.ceiling(profile.copy(ramMb = 1024)))
        assertEquals(0, AdaptivePlayback.ceiling(profile.copy(ramMb = 1023)))
        assertEquals(1080, AdaptivePlayback.ceiling(profile.copy(freeBytes = reserve + 256 * mib)))
        assertEquals(720, AdaptivePlayback.ceiling(profile.copy(freeBytes = reserve + 255 * mib)))
        assertEquals(0, AdaptivePlayback.ceiling(profile.copy(freeBytes = reserve + 63 * mib)))
        assertEquals(0, AdaptivePlayback.ceiling(profile.copy(supportedCodecs = emptySet())))
    }

    @Test fun prefersMostSeedersAcrossLanguagesAndResolutions() {
        val pt2k = source("pt-2k", 1440, 4)
        val pt1080 = source("pt-1080", 1080, 64)
        val en2k = source("en-2k", 1440, 110, "en")
        val original = source("original", 1440, 150, "ja")
        val options = listOf(pt2k, pt1080, en2k, original)
        for (items in listOf(options, options.reversed())) {
            val decision = AdaptivePlayback.decide(items, profile)
            assertEquals(1440, decision.ceiling)
            assertEquals(1440, decision.height)
            assertEquals(original, decision.source)
            assertEquals(listOf(original, en2k, pt1080, pt2k), decision.ordered)
            assertEquals("high", decision.confidence)
            assertTrue("150 seeders" in decision.reason)
        }
        assertEquals(en2k, decide(pt2k, pt1080.copy(seeds = 19), en2k).source)
        assertEquals(pt1080, decide(pt2k, pt1080).source)
    }

    @Test fun twentyIsInclusiveAndIndividualCountsAreNeverAdded() {
        val nineteen = source("19", 1440, 19)
        val twenty = source("20", 1080, 20)
        val twentyOne = source("21", 720, 21)
        assertEquals(twentyOne, decide(nineteen, twenty, twentyOne).source)
        assertEquals(twentyOne, decide(nineteen, twentyOne).source)
        val low = decide(nineteen, nineteen.copy(id = "another", seeds = 2))
        assertNull(low.source)
        assertEquals(listOf(nineteen, nineteen.copy(id = "another", seeds = 2)), low.ordered)
        assertEquals("low", low.confidence)
        assertTrue("20 seeders" in low.reason)
    }

    @Test fun neverAutomaticallyPlaysLowZeroOrUnknownSeederCounts() {
        val low = source("low", 1440, 3)
        val better = source("better", 720, 19)
        val unknown = source("unknown", 1080, null)
        val zero = source("zero", 1440, 0)
        val result = decide(zero, unknown, low, better)
        assertNull(result.source)
        assertEquals(listOf(better, low, zero, unknown), result.ordered)
        assertEquals("low", result.confidence)
        assertNull(decide(zero, unknown).source)
        assertEquals("unknown", decide(unknown).confidence)
        assertNull(decide(zero).source)
        assertEquals("low", decide(zero).confidence)
    }

    @Test fun languageOnlyBreaksEqualSeederCountsAndHintsAreIdentified() {
        val hinted = source("hint", 1440, 200, null).copy(audioHints = setOf("pt-BR"))
        val en = source("en", 1080, 20, "eng")
        val pt = source("pt", 720, 20, "Português (Brasil)")
        assertEquals(pt, decide(en, pt).source)
        assertEquals(hinted, decide(hinted, en).source)
        val hintDecision = decide(hinted, source("unknown", 1080, 300, null))
        assertEquals("unknown", hintDecision.source?.id)
        assertEquals("unknown", hintDecision.confidence)
        val other = source("other", 1440, 100, "fr")
        assertEquals(hinted, decide(other, hinted).source)
        assertEquals(other, decide(other).source)
        assertTrue("idioma" in decide(other).reason.lowercase())
        assertEquals(pt, decide(pt, en).source)
        assertEquals(other.copy(seeds = 201), decide(pt, other.copy(seeds = 201)).source)
    }

    @Test fun dieHardListsHighSeedersBeforeLowPreferredLanguageSources() {
        val options = listOf(
            source("one", 1080, 1),
            source("two", 720, 2),
            source("ten", 1080, 10),
            source("unknown", 1080, null),
            source("24", 1080, 24),
            source("39", 1080, 39),
            source("98", 1080, 98),
            source("298", 1080, 298, "en"),
            source("913", 1080, 913, null),
            source("zero", 720, 0),
        )
        val expected = listOf("913", "298", "98", "39", "24", "ten", "two", "one", "zero", "unknown")
        for (items in listOf(options, options.reversed())) {
            val result = AdaptivePlayback.decide(items, profile)
            assertEquals("913", result.source?.id)
            assertEquals(expected, result.ordered.map { it.id })
        }
    }

    @Test fun technicalEstimateDoesNotHideTheMostSeededCompatibleSource() {
        val high = source("1080p", 1080, 1058, "en")
        val low = source("720p", 720, 206)
        val limited = profile.copy(screenHeight = 720, bandwidthKbps = 6000, ramMb = 2048)
        val decision = decide(low, high, p = limited)
        assertEquals(720, decision.ceiling)
        assertEquals(high, decision.source)
        assertEquals(listOf(high, low), decision.ordered)
        assertEquals("unknown", decision.confidence)
        assertTrue("teto estimado" in decision.reason)
        assertEquals(low, decide(high, low, p = limited.copy(overrideHeight = 720)).source)
    }

    @Test fun deduplicatesTorrentAndFileWithoutCombiningSeeders() {
        val a = source("provider-a", 1440, 12).copy(torrentId = "torrent", fileIndex = 0)
        val b = a.copy(id = "provider-b", seeds = 11)
        val file2 = a.copy(id = "file-2", fileIndex = 1, height = 1080, seeds = 20)
        val options = listOf(a, b, file2)
        for (items in listOf(options, options.reversed())) {
            val result = AdaptivePlayback.decide(items, profile)
            assertEquals(file2, result.source)
            assertEquals(listOf(file2, a), result.ordered)
        }
        val onlyDuplicates = decide(a, b)
        assertEquals(1, onlyDuplicates.ordered.size)
        assertEquals("low", onlyDuplicates.confidence)
        val sameId = a.copy(id = "same", seeds = 30)
        val anotherFile = sameId.copy(fileIndex = 1)
        assertEquals(listOf(sameId, anotherFile), decide(anotherFile, sameId).ordered)
        assertEquals(decide(sameId, anotherFile).ordered, decide(anotherFile, sameId).ordered)
    }

    @Test fun tieBreaksByRegionalVariantCodecAndStableIdentity() {
        val ptPt = source("a", 1080, 30, "pt-PT")
        val ptBr = source("z", 1080, 30, "pt_BR")
        val unknownCodec = ptBr.copy(id = "b", codec = null)
        val tie = ptBr.copy(id = "c")
        val options = listOf(ptPt, ptBr, unknownCodec, tie)
        assertEquals(tie, AdaptivePlayback.decide(options, profile).source)
        assertEquals(tie, AdaptivePlayback.decide(options.reversed(), profile).source)
        val moreSeeds = ptPt.copy(seeds = 31)
        assertEquals(moreSeeds, decide(ptBr, moreSeeds).source)
    }

    @Test fun rejectsIncompatibleCodecsAndStorageButWarnsAboutRate() {
        val codec = source("hevc", 1080, 100).copy(codec = "h.265")
        val disk = source("disk", 1080, 100).copy(sizeBytes = 20_000 * mib)
        val rate = source("rate", 1080, 100).copy(bitrateKbps = 33_601)
        val good = source("good", 1080, 20)
        val result = decide(codec, disk, rate, good, p = profile.copy(supportedCodecs = setOf("avc1")))
        assertEquals(rate, result.source)
        assertEquals(listOf(rate, good), result.ordered)
        assertTrue("taxa" in result.reason)
        assertEquals("unknown", result.confidence)
        assertNull(decide(codec, disk, p = profile.copy(supportedCodecs = setOf("avc"))).source)
        assertNull(decide(good, p = profile.copy(freeBytes = reserve + 100 * mib)).source)
        assertNotNull(decide(good.copy(bitrateKbps = 33_600)).source)
    }

    @Test fun usesFileSizeAndDurationForRateWhenDeclaredRateIsMissing() {
        val slow = source("slow", 720, 100).copy(sizeBytes = 10_000_000, durationMs = 1000)
        assertEquals(slow, decide(slow).source)
        assertTrue("taxa" in decide(slow).reason)
        val explicit = slow.copy(bitrateKbps = 1000)
        assertEquals(explicit, decide(explicit).source)
    }

    @Test fun manualHeightMayExceedRecommendationButStillRequiresCodecAndSpace() {
        val high = source("high", 2160, 20).copy(bitrateKbps = 40_000, sizeBytes = 1000 * mib)
        val low = source("low", 720, 100)
        val manual = profile.copy(screenHeight = 720, bandwidthKbps = 10_000, overrideHeight = 2160)
        val decision = decide(low, high, p = manual)
        assertEquals(720, decision.ceiling)
        assertEquals(2160, decision.height)
        assertEquals(high, decision.source)
        assertEquals("manual", decision.confidence)
        assertTrue("acima" in decision.reason)
        assertNull(decide(low, p = manual).source)
        assertNull(decide(high.copy(seeds = 19), p = manual).source)
        assertNull(decide(high, p = manual.copy(supportedCodecs = setOf("hevc"))).source)
        assertNull(decide(high, p = manual.copy(freeBytes = reserve + 999 * mib)).source)
        assertEquals(low, decide(low, high, p = manual.copy(overrideHeight = null)).source)
    }

    @Test fun missingSignalsRemainUncertainAndEmptyInputHasNoSource() {
        val unknown = SourceOption("unknown")
        val result = AdaptivePlayback.decide(listOf(unknown), AdaptiveProfile())
        assertEquals(720, result.ceiling)
        assertNull(result.source)
        assertEquals(listOf(unknown), result.ordered)
        assertEquals("unknown", result.confidence)
        assertNull(AdaptivePlayback.decide(emptyList(), profile).source)
        assertTrue(AdaptivePlayback.decide(emptyList(), profile).ordered.isEmpty())
        assertEquals(2160, decide(source("too-high", 2160, 100)).height)
    }

    @Test fun parsesResolutionLabelsAndCodecAliases() {
        assertEquals(360, SourceSelectionPolicy.height("Film.360p"))
        assertEquals(1440, SourceSelectionPolicy.height("Film 2K"))
        assertEquals(2160, SourceSelectionPolicy.height("Film 4K"))
        assertEquals(4320, SourceSelectionPolicy.height("Film 8K"))
        assertEquals(1080, SourceSelectionPolicy.height("Film.1080p"))
        val hevc = source("hevc", 1080, 20).copy(codec = "hvc1")
        assertEquals(hevc, decide(hevc, p = profile.copy(supportedCodecs = setOf("H.265"))).source)
    }

    @Test fun respectsKnownDecoderLimitsForEachCodecAndManualSelection() {
        val avc = DecodeLimit(maxHeight = 1080, maxFps = 30.0, maxBitDepth = 8,
            hardwareAccelerated = true, hdrSupported = false)
        val hevc = DecodeLimit(maxHeight = 2160, maxFps = 60.0, maxBitDepth = 10,
            hardwareAccelerated = false, hdrSupported = true)
        val device = profile.copy(screenHeight = 2160, bandwidthKbps = 100_000, ramMb = 8192,
            supportedCodecs = setOf("avc", "hevc"), decodeLimits = mapOf("avc1" to avc, "h265" to hevc))
        assertEquals(2160, AdaptivePlayback.ceiling(device))
        assertEquals(1080, AdaptivePlayback.ceiling(device.copy(supportedCodecs = setOf("avc"))))
        val good = source("good", 2160, 20).copy(codec = "hevc", bitrateKbps = 32_000,
            fps = 60.0, bitDepth = 10, hdr = true)
        val tooTall = source("height", 1440, 100).copy(fps = 24.0, bitDepth = 8, hdr = false)
        val tooFast = source("fps", 1080, 100).copy(fps = 60.0, bitDepth = 8, hdr = false)
        val tooDeep = source("depth", 1080, 100).copy(fps = 30.0, bitDepth = 10, hdr = false)
        val hdr = source("hdr", 1080, 100).copy(fps = 30.0, bitDepth = 8, hdr = true)
        assertEquals(listOf(good), decide(tooTall, tooFast, tooDeep, hdr, good, p = device).ordered)
        assertNull(decide(tooTall, p = device.copy(overrideHeight = 1440)).source)
        assertNull(decide(tooFast, p = device.copy(overrideHeight = 1080)).source)
        assertEquals(good, decide(good, p = device.copy(overrideHeight = 2160)).source)
    }

    @Test fun incompleteDecoderLimitsRemainUnknownAndHardwareBreaksTies() {
        val device = profile.copy(supportedCodecs = setOf("avc", "hevc"),
            decodeLimits = mapOf("avc" to DecodeLimit(maxHeight = 720, hardwareAccelerated = true)))
        assertEquals(1440, AdaptivePlayback.ceiling(device))
        val avc = source("avc", 720, 30)
        val hevc = avc.copy(id = "hevc", codec = "hevc")
        assertEquals(avc, decide(hevc, avc, p = device).source)
        val bounded = device.copy(decodeLimits = mapOf("avc" to DecodeLimit(maxHeight = 720, maxFps = 30.0)))
        assertEquals("unknown", decide(avc, p = bounded).confidence)
        assertEquals("high", decide(avc.copy(fps = 24.0), p = bounded).confidence)
    }

    @Test fun validatedDecoderCapacityTakesPrecedenceOverRamEstimates() {
        val device = profile.copy(ramMb = 1024, supportedCodecs = setOf("avc", "hevc"),
            decodeLimits = mapOf("avc" to DecodeLimit(maxHeight = 1440, hardwareAccelerated = true)))
        assertEquals(1440, AdaptivePlayback.ceiling(device))
        val avc = source("avc", 1440, 20)
        val unknownHevc = avc.copy(id = "hevc", codec = "hevc", seeds = 100)
        val decision = decide(unknownHevc, avc, p = device)
        assertEquals(unknownHevc, decision.source)
        assertEquals("unknown", decision.confidence)
        assertTrue("memória" in decision.reason || "teto estimado" in decision.reason)
        assertEquals(480, AdaptivePlayback.ceiling(device.copy(decodeLimits = null)))
    }

    @Test fun estimatesHigherFormatRatesOnlyWhenTheFileRateIsUnknown() {
        val fastHdr = source("hdr", 1440, 100).copy(fps = 60.0, bitDepth = 10, hdr = true)
        assertEquals(fastHdr, decide(fastHdr).source)
        assertTrue("taxa" in decide(fastHdr).reason || "teto estimado" in decide(fastHdr).reason)
        val measured = fastHdr.copy(bitrateKbps = 16_000)
        assertEquals(measured, decide(measured).source)
        assertEquals(fastHdr, decide(fastHdr, p = profile.copy(bandwidthKbps = 80_000)).source)
    }
}
