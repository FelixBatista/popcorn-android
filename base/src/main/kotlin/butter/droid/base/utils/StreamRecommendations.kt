// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.utils

import android.app.ActivityManager
import android.content.Context
import android.media.MediaCodecList
import android.os.Build
import butter.droid.base.R
import butter.droid.base.ButterApplication
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.providers.media.StreamOptions
import butter.droid.base.providers.media.models.Media
import org.popcorntime.shared.AdaptivePlayback
import org.popcorntime.shared.DecodeLimit
import org.popcorntime.shared.AdaptiveProfile
import org.popcorntime.shared.AdaptiveDecision
import org.popcorntime.shared.LanguageCodes
import org.popcorntime.shared.SourceOption
import org.popcorntime.shared.SourceSelectionPolicy
import java.io.File
import java.security.MessageDigest
import java.util.Locale

/** Maps provider metadata and local device signals into the shared playback policy. */
object StreamRecommendations {
    private val decoderLimits: Map<String, DecodeLimit>? by lazy {
        runCatching {
            val names = mapOf("video/avc" to "avc", "video/hevc" to "hevc",
                "video/av01" to "av1", "video/x-vnd.on2.vp9" to "vp9")
            val limits = mutableMapOf<String, DecodeLimit>()
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filterNot { it.isEncoder }.forEach { info ->
                info.supportedTypes.forEach { mime ->
                    val name = names[mime.lowercase()] ?: return@forEach
                    val limit = runCatching {
                        val video = info.getCapabilitiesForType(mime).videoCapabilities ?: return@runCatching null
                        val height = listOf(4320, 2160, 1440, 1080, 720, 480, 360).firstOrNull { h ->
                            val width = ((h * 16 / 9 + video.widthAlignment - 1) / video.widthAlignment) * video.widthAlignment
                            video.isSizeSupported(width, h)
                        } ?: return@runCatching null
                        // A frame rate reported at the maximum size may be lower than at smaller sizes.
                        DecodeLimit(maxHeight = height,
                            hardwareAccelerated = if (Build.VERSION.SDK_INT >= 29) info.isHardwareAccelerated else null)
                    }.getOrNull() ?: return@forEach
                    val previous = limits[name]
                    if (previous == null || (limit.maxHeight ?: 0) > (previous.maxHeight ?: 0) ||
                        (limit.maxHeight == previous.maxHeight && limit.hardwareAccelerated == true)) limits[name] = limit
                }
            }
            limits.takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    fun profile(context: Context, originalLanguage: String? = null): AdaptiveProfile {
        val display = context.resources.displayMetrics
        val memory = ActivityManager.MemoryInfo()
        val ram = runCatching {
            (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(memory)
            memory.totalMem / (1024 * 1024)
        }.getOrNull()?.takeIf { it > 0 }
        val cache = generateSequence(File(ButterApplication.getStreamDir())) { it.parentFile }.firstOrNull { it.exists() }
        val override = PrefUtils.get(context, Prefs.QUALITY_DEFAULT, "auto").let(SourceSelectionPolicy::height)
        val audio = PrefUtils.get(context, Prefs.AUDIO_DEFAULT, "").ifBlank { Locale.getDefault().toLanguageTag() }
        return AdaptiveProfile(
            screenHeight = minOf(display.widthPixels, display.heightPixels).takeIf { it > 0 },
            bandwidthKbps = AdaptiveNetworkProbe.bandwidth(context),
            ramMb = ram,
            freeBytes = cache?.usableSpace,
            supportedCodecs = decoderLimits?.keys,
            decodeLimits = decoderLimits,
            preferredAudio = LanguageCodes.normalize(audio),
            originalLanguage = LanguageCodes.normalize(originalLanguage),
            overrideHeight = override,
        )
    }

    fun resolutionLabel(height: Int): String = when (height) {
        1440 -> "2K"
        2160 -> "4K"
        4320 -> "8K"
        else -> "${height}p"
    }

    /** The home and settings estimate uses the device ceiling before a title is selected. */
    fun automaticLabel(context: Context): String {
        val ceiling = AdaptivePlayback.ceiling(profile(context))
        val estimate = if (ceiling > 0) resolutionLabel(ceiling)
            else context.getString(R.string.adaptive_panel_unknown)
        return context.getString(R.string.adaptive_estimated_quality, estimate)
    }

    private fun identity(torrent: Media.Torrent): String {
        val key = (torrent.hash?.takeIf { it.isNotBlank() } ?: torrent.url.orEmpty()) + "|" + torrent.file.orEmpty()
        return MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    private fun option(torrent: Media.Torrent, label: String): SourceOption {
        val metadata = listOf(label, torrent.name, torrent.file, torrent.quality).joinToString(" ")
        // Only explicitly labelled audio fields are trusted. A language prefix on a
        // legacy movie source is supplied by its provider, separated by a middle dot.
        val languagePrefix = label.substringBefore(" · ", "").takeIf { it.isNotBlank() }?.let(LanguageCodes::normalize)
        val audioText = Regex("""(?im)\baudio\s*[:=]\s*([^\n|]+)""").find(metadata)?.groupValues?.get(1)
        val audio = (audioText?.let(LanguageCodes::inDeclaredText).orEmpty() + listOfNotNull(languagePrefix)).toSet()
        val flags = mapOf("🇧🇷" to "pt-BR", "🇵🇹" to "pt-PT", "🇺🇸" to "en-US", "🇬🇧" to "en-GB",
            "🇪🇸" to "es", "🇫🇷" to "fr", "🇯🇵" to "ja", "🇩🇪" to "de", "🇮🇹" to "it")
        val hints = flags.filterKeys { it in metadata }.values.toSet()
        return SourceOption(
            id = identity(torrent), height = SourceSelectionPolicy.height(metadata),
            sizeBytes = torrent.sizeBytes.takeIf { it > 0 }, seeds = torrent.seeds?.takeIf { it >= 0 },
            codec = SourceSelectionPolicy.codec(metadata), audioLanguages = audio,
            torrentId = torrent.hash?.takeIf { it.isNotBlank() },
            fileIndex = torrent.file?.removePrefix("__pct_file_index:")?.takeIf { torrent.file?.startsWith("__pct_file_index:") == true }?.toIntOrNull(),
            audioHints = hints,
            fps = Regex("""(?i)(\d{2,3}(?:\.\d+)?)\s*fps""").find(metadata)?.groupValues?.get(1)?.toDoubleOrNull(),
            bitDepth = Regex("""(?i)\b(8|10|12)[ -]?bit\b""").find(metadata)?.groupValues?.get(1)?.toIntOrNull(),
            hdr = if (Regex("""(?i)\bhdr(?:10\+?)?\b|dolby vision""").containsMatchIn(metadata)) true else null,
        )
    }

    fun <T> decision(context: Context, items: List<T>, torrent: (T) -> Media.Torrent,
                     label: (T) -> String, originalLanguage: String? = null): AdaptiveDecision =
        AdaptivePlayback.decide(items.map { option(torrent(it), label(it)) }, profile(context, originalLanguage))

    fun <T> order(context: Context, items: List<T>, torrent: (T) -> Media.Torrent, label: (T) -> String,
                  originalLanguage: String? = null): List<T> {
        // A manual version list includes every resolution, independent of automatic eligibility.
        return StreamOptions.bySeeders(items, { torrent(it).seeds }, { identity(torrent(it)) })
    }

    /** Explicit versions may exceed the recommendation, but must fit known technical limits. */
    fun isCompatible(context: Context, torrent: Media.Torrent, label: String): Boolean {
        val source = option(torrent, label)
        val height = source.height ?: 360
        return AdaptivePlayback.decide(listOf(source.copy(height = height)),
            profile(context).copy(overrideHeight = height)).compatible.isNotEmpty()
    }

    fun <T> recommended(context: Context, items: List<T>, torrent: (T) -> Media.Torrent, label: (T) -> String,
                        originalLanguage: String? = null): T? {
        val options = items.map { option(torrent(it), label(it)) }
        val source = AdaptivePlayback.decide(options, profile(context, originalLanguage)).source ?: return null
        return items.getOrNull(options.indexOf(source))
    }

    fun order(context: Context, torrents: List<Media.Torrent>): List<Media.Torrent> =
        order(context, torrents, { it }, { it.quality.orEmpty() })
}
