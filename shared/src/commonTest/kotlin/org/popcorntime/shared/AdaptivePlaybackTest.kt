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

    @Test fun prefersLanguageBeforeResolutionWhenThereAreEnoughSeeders() {
        val pt2k = source("pt-2k", 1440, 4)
        val pt1080 = source("pt-1080", 1080, 64)
        val en2k = source("en-2k", 1440, 110, "en")
        val original = source("original", 1440, 150, "ja")
        val options = listOf(pt2k, pt1080, en2k, original)
        for (items in listOf(options, options.reversed())) {
            val decision = AdaptivePlayback.decide(items, profile)
            assertEquals(1440, decision.ceiling)
            assertEquals(1080, decision.height)
            assertEquals(pt1080, decision.source)
            assertEquals(pt1080, decision.ordered.first())
            assertEquals("high", decision.confidence)
            assertTrue("português" in decision.reason)
            assertTrue("4 seeders" in decision.reason)
            assertTrue("64 seeders" in decision.reason)
        }
        assertEquals(en2k, decide(pt2k, pt1080.copy(seeds = 19), en2k, original).source)
        assertEquals(original, decide(pt2k, en2k.copy(seeds = 19), original).source)
    }

    @Test fun twentyIsInclusiveAndIndividualCountsAreNeverAdded() {
        val nineteen = source("19", 1440, 19)
        val twenty = source("20", 1080, 20)
        val twentyOne = source("21", 720, 21)
        assertEquals(twenty, decide(nineteen, twenty, twentyOne).source)
        assertEquals(twentyOne, decide(nineteen, twentyOne).source)
        val low = decide(nineteen, nineteen.copy(id = "another", seeds = 2))
        assertEquals(nineteen, low.source)
        assertEquals("low", low.confidence)
        assertTrue("Disponibilidade baixa" in low.reason)
    }

    @Test fun usesHighestPositiveCountWhenAllTargetSourcesAreBelowThreshold() {
        val low = source("low", 1440, 3)
        val better = source("better", 720, 19)
        val unknown = source("unknown", 1080, null)
        val zero = source("zero", 1440, 0)
        val result = decide(zero, unknown, low, better)
        assertEquals(better, result.source)
        assertEquals("low", result.confidence)
        assertEquals(unknown, decide(zero, unknown).source)
        assertEquals("unknown", decide(zero, unknown).confidence)
        assertEquals(zero, decide(zero).source)
        assertEquals("low", decide(zero).confidence)
    }

    @Test fun declaredAudioWinsOverHintsAndUnknownAudioIsIdentified() {
        val hinted = source("hint", 1440, 200, null).copy(audioHints = setOf("pt-BR"))
        val en = source("en", 1080, 20, "eng")
        val pt = source("pt", 720, 20, "Português (Brasil)")
        assertEquals(pt, decide(hinted, en, pt).source)
        assertEquals(en, decide(hinted, en).source)
        val hintDecision = decide(hinted, source("unknown", 2160, 300, null))
        assertEquals(hinted, hintDecision.source)
        assertEquals("unknown", hintDecision.confidence)
        val other = source("other", 1440, 100, "fr")
        assertEquals(hinted, decide(other, hinted).source)
        assertEquals(other, decide(other).source)
        assertTrue("idioma" in decide(other).reason.lowercase())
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

    @Test fun rejectsIncompatibleCodecsRatesAndStorage() {
        val codec = source("hevc", 1080, 100).copy(codec = "h.265")
        val disk = source("disk", 1080, 100).copy(sizeBytes = 20_000 * mib)
        val rate = source("rate", 1080, 100).copy(bitrateKbps = 33_601)
        val good = source("good", 1080, 20)
        val result = decide(codec, disk, rate, good, p = profile.copy(supportedCodecs = setOf("avc1")))
        assertEquals(good, result.source)
        assertEquals(listOf(good), result.ordered)
        assertNull(decide(codec, disk, rate, p = profile.copy(supportedCodecs = setOf("avc"))).source)
        assertNull(decide(good, p = profile.copy(freeBytes = reserve + 100 * mib)).source)
        assertNotNull(decide(good.copy(bitrateKbps = 33_600)).source)
    }

    @Test fun usesFileSizeAndDurationForRateWhenDeclaredRateIsMissing() {
        val slow = source("slow", 720, 100).copy(sizeBytes = 10_000_000, durationMs = 1000)
        assertNull(decide(slow).source)
        val explicit = slow.copy(bitrateKbps = 1000)
        assertEquals(explicit, decide(explicit).source)
    }

    @Test fun manualHeightMayExceedRecommendationButStillRequiresCodecAndSpace() {
        val high = source("high", 2160, 5).copy(bitrateKbps = 40_000, sizeBytes = 1000 * mib)
        val low = source("low", 720, 100)
        val manual = profile.copy(screenHeight = 720, bandwidthKbps = 10_000, overrideHeight = 2160)
        val decision = decide(low, high, p = manual)
        assertEquals(720, decision.ceiling)
        assertEquals(2160, decision.height)
        assertEquals(high, decision.source)
        assertEquals("manual", decision.confidence)
        assertTrue("acima" in decision.reason)
        assertNull(decide(low, p = manual).source)
        assertNull(decide(high, p = manual.copy(supportedCodecs = setOf("hevc"))).source)
        assertNull(decide(high, p = manual.copy(freeBytes = reserve + 999 * mib)).source)
        assertEquals(low, decide(low, high, p = manual.copy(overrideHeight = null)).source)
    }

    @Test fun missingSignalsRemainUncertainAndEmptyInputHasNoSource() {
        val unknown = SourceOption("unknown")
        val result = AdaptivePlayback.decide(listOf(unknown), AdaptiveProfile())
        assertEquals(720, result.ceiling)
        assertEquals(unknown, result.source)
        assertEquals("unknown", result.confidence)
        assertNull(AdaptivePlayback.decide(emptyList(), profile).source)
        assertTrue(AdaptivePlayback.decide(emptyList(), profile).ordered.isEmpty())
        assertNull(decide(source("too-high", 2160, 100)).source)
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
        assertEquals(avc, decide(unknownHevc, avc, p = device).source)
        assertEquals(480, AdaptivePlayback.ceiling(device.copy(decodeLimits = null)))
    }

    @Test fun estimatesHigherFormatRatesOnlyWhenTheFileRateIsUnknown() {
        val fastHdr = source("hdr", 1440, 100).copy(fps = 60.0, bitDepth = 10, hdr = true)
        assertNull(decide(fastHdr).source)
        val measured = fastHdr.copy(bitrateKbps = 16_000)
        assertEquals(measured, decide(measured).source)
        assertEquals(fastHdr, decide(fastHdr, p = profile.copy(bandwidthKbps = 80_000)).source)
    }
}
