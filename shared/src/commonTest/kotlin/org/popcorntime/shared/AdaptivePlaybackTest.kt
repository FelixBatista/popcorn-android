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

    @Test fun respectsMemoryCacheAndDecoderInAdditionToNetworkAndScreen() {
        assertEquals(1080, AdaptivePlayback.ceiling(profile.copy(ramMb = 2048)))
        assertEquals(480, AdaptivePlayback.ceiling(profile.copy(ramMb = 1024)))
        assertEquals(0, AdaptivePlayback.ceiling(profile.copy(ramMb = 1023)))
        assertEquals(1080, AdaptivePlayback.ceiling(profile.copy(freeBytes = reserve + 256 * mib)))
        assertEquals(720, AdaptivePlayback.ceiling(profile.copy(freeBytes = reserve + 255 * mib)))
        assertEquals(0, AdaptivePlayback.ceiling(profile.copy(freeBytes = reserve + 63 * mib)))
        assertEquals(0, AdaptivePlayback.ceiling(profile.copy(supportedCodecs = emptySet())))
    }

    @Test fun prefersResolutionThenDeclaredAudioThenSeeders() {
        val pt1080 = source("pt1080", 1080, 35)
        val en1080 = source("en1080", 1080, 300, "en")
        val pt720 = source("pt720", 720, 800)
        val options = listOf(pt720, en1080, pt1080)
        for (items in listOf(options, options.reversed())) {
            val result = AdaptivePlayback.decide(items, profile)
            assertEquals(pt1080, result.source)
            assertEquals(listOf(pt1080, en1080, pt720), result.ordered)
        }
        assertEquals(en1080, decide(pt1080.copy(seeds = 19), en1080, pt720).source)
        assertEquals(pt720, decide(pt1080.copy(seeds = 19), en1080.copy(seeds = 19), pt720).source)
        val betterPt = pt1080.copy(id = "better", seeds = 40)
        assertEquals(betterPt, decide(pt1080, betterPt, en1080).source)
    }

    @Test fun favorsExactRegionalAndMultilingualAudioBeforeSeeders() {
        val regional = source("regional", 1080, 900, "pt-PT")
        val exact = source("exact", 1080, 20, "pt_BR")
        val multilingual = source("multi", 1080, 30, "en").copy(audioLanguages = setOf("en", "pt-BR"))
        val hint = source("hint", 1080, 1000, null).copy(audioHints = setOf("pt-BR"))
        assertEquals(multilingual, decide(regional, exact, multilingual, hint).source)
        assertEquals(exact, decide(regional, exact, hint).source)
        assertEquals(regional, decide(regional, hint).source)
        assertEquals(hint, decide(hint).source)
        assertTrue("indício" in decide(hint).reason)
    }

    @Test fun requiresTwentyKnownSeedersAndPreservesExplicitCompatibility() {
        val nineteen = source("19", 1080, 19)
        val twenty = source("20", 720, 20)
        val unknown = source("unknown", 1080, null)
        val zero = source("zero", 720, 0)
        val result = decide(nineteen, twenty, unknown, zero)
        assertEquals(twenty, result.source)
        assertEquals(listOf(twenty), result.ordered)
        assertEquals(setOf(nineteen, twenty, unknown, zero), result.compatible.toSet())
        val low = decide(nineteen, unknown)
        assertNull(low.source)
        assertTrue(low.ordered.isEmpty())
        assertEquals("low", low.confidence)
        assertEquals("unknown", decide(unknown).confidence)
        assertNull(decide().source)
    }

    @Test fun excludesSourcesAboveCeilingOrRateAndKeepsManualChoices() {
        val high = source("high", 2160, 100)
        val rate = source("rate", 720, 200).copy(bitrateKbps = 7001)
        val good = source("good", 720, 20).copy(bitrateKbps = 7000)
        val unknown = SourceOption("unknown", seeds = 100)
        val limited = profile.copy(screenHeight = 1080, bandwidthKbps = 10_000)
        val result = decide(high, rate, good, unknown, p = limited)
        assertEquals(good, result.source)
        assertEquals(listOf(good), result.ordered)
        assertEquals(setOf(high, rate, good, unknown), result.compatible.toSet())
        val manual = decide(high, rate, good, p = limited.copy(overrideHeight = 2160))
        assertEquals(high, manual.source)
        assertEquals("manual", manual.confidence)
        assertTrue("acima" in manual.reason)
        assertNull(decide(high.copy(seeds = 19), p = limited.copy(overrideHeight = 2160)).source)
        assertNull(decide(high, p = limited.copy(overrideHeight = 720)).source)
    }

    @Test fun usesFileSizeAndDurationForRateAndFormatEstimatesWhenAbsent() {
        val slow = source("slow", 720, 100).copy(sizeBytes = 10_000_000, durationMs = 1000)
        val explicit = slow.copy(bitrateKbps = 1000)
        assertNull(decide(slow).source)
        assertEquals(explicit, decide(explicit).source)
        val fastHdr = source("hdr", 1440, 100).copy(fps = 60.0, bitDepth = 10, hdr = true)
        assertNull(decide(fastHdr).source)
        assertEquals(fastHdr.copy(bitrateKbps = 16_000), decide(fastHdr.copy(bitrateKbps = 16_000)).source)
        assertEquals(fastHdr, decide(fastHdr, p = profile.copy(bandwidthKbps = 80_000)).source)
    }

    @Test fun limitsStorageCodecsAndValidatedDecodersEvenForManualChoices() {
        val avc = DecodeLimit(maxHeight = 1080, maxFps = 30.0, maxBitDepth = 8,
            hardwareAccelerated = true, hdrSupported = false)
        val hevc = DecodeLimit(maxHeight = 2160, maxFps = 60.0, maxBitDepth = 10, hdrSupported = true)
        val device = profile.copy(screenHeight = 2160, bandwidthKbps = 100_000, ramMb = 8192,
            supportedCodecs = setOf("avc", "hevc"), decodeLimits = mapOf("avc1" to avc, "h265" to hevc))
        val good = source("good", 2160, 20).copy(codec = "hvc1", bitrateKbps = 32_000,
            fps = 60.0, bitDepth = 10, hdr = true)
        val tooTall = source("height", 1440, 100)
        val tooFast = source("fps", 1080, 100).copy(fps = 60.0)
        val tooDeep = source("depth", 1080, 100).copy(bitDepth = 10)
        val hdr = source("hdr", 1080, 100).copy(hdr = true)
        assertEquals(2160, AdaptivePlayback.ceiling(device))
        assertEquals(1080, AdaptivePlayback.ceiling(device.copy(supportedCodecs = setOf("avc"))))
        val result = decide(tooTall, tooFast, tooDeep, hdr, good, p = device)
        assertEquals(listOf(good), result.ordered)
        assertEquals(listOf(good), result.compatible)
        assertNull(decide(tooTall, p = device.copy(overrideHeight = 1440)).source)
        assertNull(decide(good, p = device.copy(freeBytes = 0)).source)
        assertNull(decide(good.copy(sizeBytes = 20_000 * mib), p = device).source)
    }

    @Test fun deduplicatesTorrentFilesWithoutAddingSeeders() {
        val a = source("provider-a", 1080, 20).copy(torrentId = "torrent", fileIndex = 0)
        val b = a.copy(id = "provider-b", seeds = 19)
        val file = a.copy(id = "file-2", fileIndex = 1, height = 720)
        for (items in listOf(listOf(a, b, file), listOf(file, b, a))) {
            val result = AdaptivePlayback.decide(items, profile)
            assertEquals(listOf(a, file), result.ordered)
            assertEquals(setOf(a, file), result.compatible.toSet())
        }
        assertNull(decide(a.copy(seeds = 12), b.copy(seeds = 11)).source)
    }

    @Test fun reservesThirdAttemptForLowerResolution() {
        val first = source("first", 1080, 50)
        val second = source("second", 1080, 40)
        val third = source("third", 1080, 30)
        val lower = source("lower", 720, 500)
        val result = decide(third, lower, first, second)
        assertEquals(listOf(first, second, lower, third), result.ordered)
        assertEquals(listOf(first, second, third), decide(third, lower, first, second,
            p = profile.copy(overrideHeight = 1080)).ordered)
    }

    @Test fun missingNetworkUsesProvisionalCeilingAndManualUnknownsRemainCompatible() {
        val unknown = SourceOption("unknown", seeds = 100)
        val high = source("high", 1080, 100)
        val low = source("low", 720, 20)
        val result = decide(unknown, high, low, p = AdaptiveProfile())
        assertEquals(low, result.source)
        assertEquals(listOf(low), result.ordered)
        assertEquals(setOf(unknown, high, low), result.compatible.toSet())
        assertNotNull(decide(high, p = AdaptiveProfile(overrideHeight = 1080)).source)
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

    @Test fun decoderEvidenceAndUnknownMetadataRemainDistinct() {
        val device = profile.copy(supportedCodecs = setOf("avc", "hevc"),
            decodeLimits = mapOf("avc" to DecodeLimit(maxHeight = 720, maxFps = 30.0, hardwareAccelerated = true)))
        val avc = source("avc", 720, 30)
        val hevc = avc.copy(id = "hevc", codec = "hevc")
        assertEquals(avc, decide(hevc, avc, p = device).source)
        assertEquals("unknown", decide(avc, p = device).confidence)
        assertEquals("high", decide(avc.copy(fps = 24.0), p = device).confidence)
        val validated = device.copy(ramMb = 1024,
            decodeLimits = mapOf("avc" to DecodeLimit(maxHeight = 1440, hardwareAccelerated = true)))
        assertEquals(1440, AdaptivePlayback.ceiling(validated))
        assertEquals(480, AdaptivePlayback.ceiling(validated.copy(decodeLimits = null)))
    }

    @Test fun warningsUseKnownConstraintsWhenNetworkIsUnmeasured() {
        assertEquals(720, AdaptivePlayback.ceiling(AdaptiveProfile()))
        assertEquals(4320, AdaptivePlayback.warningCeiling(AdaptiveProfile()))
        assertEquals(1080, AdaptivePlayback.warningCeiling(AdaptiveProfile(screenHeight = 1080)))
        assertEquals(0, AdaptivePlayback.warningCeiling(AdaptiveProfile(bandwidthKbps = 0)))
    }
}
