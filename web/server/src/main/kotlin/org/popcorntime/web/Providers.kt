package org.popcorntime.web

import kotlinx.serialization.json.*
import org.popcorntime.shared.CatalogCodec
import org.popcorntime.shared.CatalogPaths
import org.popcorntime.shared.CatalogTitle
import org.popcorntime.shared.LanguageCodes
import org.popcorntime.shared.SourceEnvironment
import org.popcorntime.shared.SourceOption
import org.popcorntime.shared.SourceSelectionPolicy
import org.popcorntime.shared.StreamSource
import org.popcorntime.shared.TitleType
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.concurrent.TimeUnit

internal val json = Json { ignoreUnknownKeys = true }
private const val MAX_PROVIDER_STREAMS = 2048
private const val MAX_API_STREAMS = 1024

internal data class PlayableSource(
    val label: String,
    val fileIndex: Int? = null,
    val magnet: String? = null,
    val fixtureFile: Path? = null,
    val fixtureTorrent: Path? = null,
    val filename: String? = null,
    val seeds: Int? = null,
    val audioLanguages: Set<String> = emptySet(),
    val audioEvidence: String = "unknown",
    val languageHints: Set<String> = emptySet(),
    val subtitleLanguages: Set<String> = emptySet(),
    val sizeBytes: Long? = null,
    val durationMs: Long? = null,
    val bitrateKbps: Long? = null,
)

internal interface MediaProvider {
    fun catalog(type: TitleType, search: String, page: Int): List<CatalogTitle>
    fun details(type: TitleType, id: String): CatalogTitle?
    fun streams(type: TitleType, id: String): List<PlayableSource>
}

// These public UDP trackers are used only for remote catalog streams with no tracker parameter.
// Announcing reveals the torrent info-hash and the client's IP to each tracker. Set
// WEB_PUBLIC_TRACKERS=off to disable the fallback. Manual magnets and fixtures never use it.
// List source https://ngosang.github.io/trackerslist/
private val publicUdpTrackers = listOf(
    "udp://open.stealth.si:80/announce",
    "udp://tracker.torrent.eu.org:451/announce",
    "udp://tracker.opentrackr.org:1337/announce",
)

internal fun publicTrackersEnabled(value: String?): Boolean = !value.orEmpty().trim().equals("off", true)

internal fun StreamSource.playable(
    usePublicTrackers: Boolean = false,
    normalizer: TrackerNormalizer = trackerNormalizer,
    lookupBudget: TrackerLookupBudget? = null,
): PlayableSource? {
    val original = normalizer.normalize(location, lookupBudget) ?: return null
    // An invalid or private tracker still counts as a supplied tracker. Never replace a
    // provider's explicit tracker choice with third-party announcements.
    val hasTracker = runCatching {
        location.substringAfter('?', "").split('&').any {
            URLDecoder.decode(it.substringBefore('='), StandardCharsets.UTF_8).equals("tr", true)
        }
    }.getOrDefault(true)
    val magnet = if (usePublicTrackers && !hasTracker) {
        val augmented = original.magnet + publicUdpTrackers.joinToString("") {
            "&tr=" + java.net.URLEncoder.encode(it, StandardCharsets.UTF_8)
        }
        normalizer.normalize(augmented, lookupBudget)?.magnet ?: original.magnet
    } else original.magnet
    return withMetadata(PlayableSource(label, fileIndex, magnet = magnet))
}

// Flags are interpreted only in an explicitly marked audio section, or retained as
// uncertain hints when a whole line consists of flags. Multilingual countries
// without a clear convention are deliberately absent.
private val languageFlags = linkedMapOf(
    "🇬🇧" to "en-GB", "🇺🇸" to "en-US", "🇧🇷" to "pt-BR", "🇵🇹" to "pt-PT",
    "🇫🇷" to "fr", "🇮🇹" to "it", "🇩🇪" to "de", "🇪🇸" to "es",
    "🇯🇵" to "ja", "🇰🇷" to "ko", "🇷🇺" to "ru", "🇵🇱" to "pl",
    "🇲🇽" to "es-MX", "🇦🇷" to "es-AR", "🇹🇷" to "tr",
)
private val audioMarker = Regex(
    """(?<![\p{L}\d])(?:multi[\s-]+audio|audio|áudio|dubbing|dubbed|dublagem|dublado|dublada)\s*(?::|=|/|\||[–—]|\s-\s)\s*""",
    RegexOption.IGNORE_CASE)
private val subtitleMarker = Regex(
    """(?<![\p{L}\d])(?:eng(?:lish)?[ ._-]*subs?|subtitles?|subs?|legendas?|leg)(?![\p{L}\d])""",
    RegexOption.IGNORE_CASE)
private val subtitleField = Regex(
    """(?<![\p{L}\d])(?:subtitles?|subs?|legendas?|leg)\s*[:=]\s*""", RegexOption.IGNORE_CASE)
private val nextField = Regex(
    """(?<![\p{L}\d])(?:seeds?|seeders?|size|video|codec|quality|resolution)\s*[:=]""", RegexOption.IGNORE_CASE)
private val seedPatterns = listOf(
    Regex("""👤\uFE0F?\s*([0-9]+)(?![\p{L}\d_.,]|\s*/\s*\d)"""),
    Regex("""(?<![\p{L}\d])(?:seeds?|seeders?)\s*[:=]\s*([0-9]+)(?![\p{L}\d_.,]|\s*/\s*\d)""", RegexOption.IGNORE_CASE),
    Regex("""(?<![\p{L}\d_.,])([0-9]+)\s+(?:seeds?|seeders?)(?![\p{L}\d_])""", RegexOption.IGNORE_CASE),
)

internal data class LabelEvidence(
    val audio: Set<String>, val hints: Set<String>, val subtitles: Set<String>, val seeds: Int?,
)

/** Parse only marked sections of the original label, before any display truncation. */
internal fun labelEvidence(label: String): LabelEvidence {
    val audio = linkedSetOf<String>()
    val hints = linkedSetOf<String>()
    val subtitles = linkedSetOf<String>()
    fun declared(segment: String): Set<String> {
        var text = segment
        languageFlags.forEach { (flag, code) -> text = text.replace(flag, " " + code + " ") }
        return LanguageCodes.inDeclaredText(text)
    }
    val original = label.take(65_536)
    var subtitleSection = false
    for (line in original.lineSequence()) {
        val subOnLine = subtitleMarker.find(line)
        val possibleAudio = audioMarker.find(line)
        val marker = possibleAudio?.takeIf { subOnLine == null || it.range.first < subOnLine.range.first }
        if (marker != null) subtitleSection = false
        if (marker != null) {
            val tail = line.substring(marker.range.last + 1)
            val sub = subtitleMarker.find(tail)
            val field = nextField.find(tail)
            val end = listOfNotNull(sub?.range?.first, field?.range?.first).minOrNull() ?: tail.length
            val segment = tail.substring(0, end)
            // A trailing bare subtitle marker after flags does not identify which
            // flags belong to audio. A field separator or colon makes the scope clear.
            val ambiguous = sub != null && end == sub.range.first &&
                languageFlags.keys.any { it in segment } &&
                !segment.trimEnd().endsWithAny("/", "|", ";", ",") &&
                !tail.substring(sub.range.last + 1).trimStart().startsWith(":")
            if (!ambiguous) audio.addAll(declared(segment))
        } else if (!subtitleSection && subOnLine == null) {
            var remainder = line.trim()
            val found = linkedSetOf<String>()
            for ((flag, code) in languageFlags) {
                if (flag in remainder) {
                    found.add(code)
                    remainder = remainder.replace(flag, "")
                }
            }
            if (found.isNotEmpty() && remainder.all { it.isWhitespace() || it in "/|,+" }) hints.addAll(found)
        }
        if (subOnLine != null) subtitleSection = true
        subtitleField.find(line)?.let { match ->
            val tail = line.substring(match.range.last + 1)
            val end = nextField.find(tail)?.range?.first ?: tail.length
            subtitles.addAll(declared(tail.substring(0, end)))
        }
    }
    val seeds = seedPatterns.asSequence().flatMap { it.findAll(original) }
        .mapNotNull { it.groupValues[1].toIntOrNull() }.distinct().toList().singleOrNull()
    return LabelEvidence(audio.take(16).toSet(), hints.take(16).toSet(), subtitles.take(16).toSet(), seeds)
}

private fun String.endsWithAny(vararg suffixes: String): Boolean = suffixes.any(::endsWith)

private fun StreamSource.withMetadata(source: PlayableSource): PlayableSource {
    val parsed = labelEvidence(label)
    val structured = audioLanguages.isNotEmpty()
    val explicit = !structured && parsed.audio.isNotEmpty()
    return source.copy(
        filename = filename ?: source.filename,
        seeds = seeds ?: parsed.seeds,
        audioLanguages = if (structured) audioLanguages else parsed.audio,
        audioEvidence = if (structured) "structured" else if (explicit) "explicit" else "unknown",
        languageHints = parsed.hints,
        subtitleLanguages = subtitleLanguages.ifEmpty { parsed.subtitles },
        sizeBytes = sizeBytes, durationMs = durationMs, bitrateKbps = bitrateKbps,
    )
}

/** The reason counts stay on the server and never include tracker destinations. */
internal enum class TrackerDiscard {
    INVALID, DUPLICATE, DNS_BUDGET, DNS_FAILURE, NON_PUBLIC, HTTP_HOSTNAME, LIMIT
}

/** Limits new DNS lookups across every source in one provider response. */
internal class TrackerLookupBudget(private var remaining: Int = 32) {
    fun take(): Boolean {
        if (remaining <= 0) return false
        remaining--
        return true
    }
}

internal data class NormalizedMagnet(
    val magnet: String,
    val trackersAccepted: Int,
    val discarded: Map<TrackerDiscard, Int>,
)

/** Limits DNS lookups independently of accepted trackers and pins all destinations. */
internal class TrackerNormalizer(
    private val resolver: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() },
    private val nanoTime: () -> Long = System::nanoTime,
    private val dnsBudget: Int = 32,
) {
    private val cache = object : LinkedHashMap<String, Pair<Long, List<InetAddress>>>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, List<InetAddress>>>): Boolean =
            size > 512
    }
    private val ttl = TimeUnit.SECONDS.toNanos(60)

    fun normalize(raw: String, lookupBudget: TrackerLookupBudget? = null): NormalizedMagnet? {
        if (raw.length !in 10..8192 || !raw.startsWith("magnet:?", ignoreCase = true)) return null
        val pairs = try {
            raw.substringAfter('?').split('&').take(100).map {
                URLDecoder.decode(it.substringBefore('='), StandardCharsets.UTF_8) to
                    URLDecoder.decode(it.substringAfter('=', ""), StandardCharsets.UTF_8)
            }
        } catch (_: IllegalArgumentException) { return null }
        val hash = pairs.firstOrNull { (key, value) ->
            key.equals("xt", true) && value.matches(Regex("urn:btih:(?:[a-fA-F0-9]{40}|[a-zA-Z2-7]{32})", RegexOption.IGNORE_CASE))
        }?.second ?: return null

        val discarded = mutableMapOf<TrackerDiscard, Int>()
        fun discard(reason: TrackerDiscard) { discarded[reason] = (discarded[reason] ?: 0) + 1 }
        val budget = lookupBudget ?: TrackerLookupBudget(dnsBudget)
        val seen = mutableSetOf<String>()
        val pinned = linkedSetOf<String>()
        for ((key, tracker) in pairs) {
            if (!key.equals("tr", true)) continue
            val uri = runCatching { URI(tracker) }.getOrNull()
            val scheme = uri?.scheme?.lowercase(Locale.ROOT)
            val host = uri?.host?.removeSurrounding("[", "]")?.lowercase(Locale.ROOT)
            if (uri == null || scheme !in setOf("udp", "http", "https") || host.isNullOrEmpty() ||
                uri.userInfo != null || uri.rawFragment != null || host.contains('%') ||
                !(uri.port in 1..65535 || (uri.port == -1 && scheme != "udp")) ||
                host.trimEnd('.') == "localhost" || host.trimEnd('.').endsWith(".localhost") ||
                host.trimEnd('.').endsWith(".local")) {
                discard(TrackerDiscard.INVALID)
                continue
            }
            val numeric = host.contains(':') || host.matches(Regex("(?:[0-9]{1,3}\\.){3}[0-9]{1,3}"))
            if (!numeric && host.matches(Regex("[0-9.]+"))) {
                discard(TrackerDiscard.INVALID)
                continue
            }
            // HTTP transports need the original Host and TLS identity. Until the engine can pin
            // both safely, only accept an already numeric HTTP(S) destination.
            if (scheme != "udp" && !numeric) {
                discard(TrackerDiscard.HTTP_HOSTNAME)
                continue
            }
            val port = if (uri.port == -1 && scheme == "http") 80 else if (uri.port == -1 && scheme == "https") 443 else uri.port
            val trackerKey = "$scheme|$host|$port|${uri.rawPath.orEmpty()}|${uri.rawQuery.orEmpty()}"
            if (!seen.add(trackerKey)) {
                discard(TrackerDiscard.DUPLICATE)
                continue
            }
            val addresses: List<InetAddress> = if (numeric) {
                runCatching { listOf(InetAddress.getByName(host)) }.getOrDefault(emptyList())
            } else {
                val now = nanoTime()
                val cached = synchronized(cache) { cache[host]?.takeIf { now - it.first < ttl }?.second }
                if (cached != null) cached
                else {
                    if (!budget.take()) {
                        discard(TrackerDiscard.DNS_BUDGET)
                        continue
                    }
                    val resolved = runCatching { resolver(host) }.getOrDefault(emptyList())
                    synchronized(cache) { cache[host] = now to resolved }
                    resolved
                }
            }
            if (addresses.isEmpty()) {
                discard(TrackerDiscard.DNS_FAILURE)
                continue
            }
            if (!addresses.all(::isPublicAddress)) {
                discard(TrackerDiscard.NON_PUBLIC)
                continue
            }
            val address = addresses.firstOrNull { it is Inet4Address } ?: addresses.first()
            val literal = if (address is Inet6Address) "[${address.hostAddress}]" else address.hostAddress
            val destination = buildString {
                append(scheme).append("://").append(literal)
                if (uri.port != -1) append(':').append(uri.port)
                append(uri.rawPath.orEmpty())
                uri.rawQuery?.let { append('?').append(it) }
            }
            if (destination in pinned) {
                discard(TrackerDiscard.DUPLICATE)
            } else if (pinned.size >= 12) {
                discard(TrackerDiscard.LIMIT)
            } else {
                pinned.add(destination)
            }
        }
        fun encode(value: String) = java.net.URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20")
        val magnet = buildString {
            append("magnet:?xt=urn:btih:").append(hash.substringAfterLast(':'))
            pairs.firstOrNull { it.first.equals("dn", true) }?.second?.take(256)?.let { append("&dn=").append(encode(it)) }
            pinned.forEach { append("&tr=").append(encode(it)) }
        }
        return NormalizedMagnet(magnet, pinned.size, discarded.toMap())
    }
}

private val trackerNormalizer = TrackerNormalizer()

/** Only retain torrent identifiers and validated, pinned trackers. */
internal fun normalizeMagnet(raw: String): String? = trackerNormalizer.normalize(raw)?.magnet

/** Identifies the same torrent file across provider results and opaque source handles. */
internal fun PlayableSource.torrentIdentity(): String? {
    val hash = magnet?.substringAfter("magnet:?xt=urn:btih:", "")?.substringBefore('&')
        ?.takeIf { it.matches(Regex("[a-fA-F0-9]{40}|[a-zA-Z2-7]{32}")) } ?: return null
    val hex = if (hash.length == 40) hash.lowercase(Locale.ROOT) else {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        val bytes = StringBuilder()
        var bits = 0
        var value = 0
        for (char in hash.uppercase(Locale.ROOT)) {
            value = (value shl 5) or alphabet.indexOf(char)
            bits += 5
            if (bits >= 8) {
                bits -= 8
                bytes.append("%02x".format((value shr bits) and 255))
            }
        }
        bytes.toString()
    }
    return "$hex:${fileIndex ?: "auto"}"
}

/** An internal identity is never sent to the browser. */
private fun PlayableSource.selectionIdentity(): String =
    torrentIdentity()?.let { "torrent:$it" }
        ?: fixtureTorrent?.let { "fixture-torrent:$it:$fileIndex" }
        ?: fixtureFile?.let { "fixture-file:$it" }
        ?: "source:$fileIndex\u0000$filename\u0000$label"

private fun mergeSources(group: List<PlayableSource>): PlayableSource {
    val first = group.first()
    val label = group.sortedWith(compareByDescending<PlayableSource> { it.label.length }.thenBy { it.label }).first().label
    val evidence = when {
        group.any { it.audioEvidence == "structured" && it.audioLanguages.isNotEmpty() } -> "structured"
        group.any { it.audioEvidence == "explicit" && it.audioLanguages.isNotEmpty() } -> "explicit"
        else -> "unknown"
    }
    fun languages(values: Sequence<String>) = values.distinct().sorted().take(16).toSet()
    return first.copy(
        label = label,
        filename = group.mapNotNull { it.filename }.minOrNull(),
        seeds = group.mapNotNull { it.seeds }.maxOrNull(),
        audioEvidence = evidence,
        audioLanguages = languages(group.asSequence().filter { it.audioEvidence == evidence }
            .flatMap { it.audioLanguages.asSequence() }),
        languageHints = languages(group.asSequence().flatMap { it.languageHints.asSequence() }),
        subtitleLanguages = languages(group.asSequence().flatMap { it.subtitleLanguages.asSequence() }),
        sizeBytes = group.mapNotNull { it.sizeBytes }.maxOrNull(),
        durationMs = group.mapNotNull { it.durationMs }.maxOrNull(),
        bitrateKbps = group.mapNotNull { it.bitrateKbps }.maxOrNull(),
    )
}

/** Keep the best source for each resolution and declared audio language when a limit applies. */
private fun <T> diverseSources(
    ranked: List<T>, limit: Int, metadata: (T) -> Pair<Int?, Set<String>>,
): List<T> {
    if (ranked.size <= limit) return ranked
    val representatives = mutableSetOf<Int>()
    val seen = mutableSetOf<Pair<Int?, String?>>()
    ranked.forEachIndexed { index, source ->
        val (height, languages) = metadata(source)
        val keys: List<String?> = languages.mapNotNull(LanguageCodes::normalize)
            .takeIf { it.isNotEmpty() } ?: listOf(null)
        for (language in keys) {
            if (seen.add(height to language)) representatives.add(index)
        }
    }
    if (representatives.size >= limit) {
        return ranked.filterIndexed { index, _ -> index in representatives }.take(limit)
    }
    val selected = representatives.toMutableSet()
    for (index in ranked.indices) {
        if (selected.size >= limit) break
        selected.add(index)
    }
    return ranked.filterIndexed { index, _ -> index in selected }
}

/**
 * Merge duplicate metadata and retain sources across resolutions and audio
 * languages before applying the response limit. The browser selects playback.
 */
internal fun prepareSources(found: List<PlayableSource>): List<Pair<PlayableSource, Int>> {
    val groups = found.sortedWith(compareByDescending<PlayableSource> { it.seeds?.takeIf { n -> n >= 0 } ?: -1 }
        .thenBy { it.selectionIdentity() }).groupBy { it.selectionIdentity() }.entries
    val merged = groups.map { (id, entries) -> id to mergeSources(entries) }
    val order = SourceSelectionPolicy.order(
        merged.map { (id, source) -> SourceOption(id = id, seeds = source.seeds) },
        SourceEnvironment(),
    ).mapIndexed { index, option -> option.id to index }.toMap()
    val ranked = merged.sortedBy { (id, _) -> order.getValue(id) }
    return diverseSources(ranked, MAX_API_STREAMS) { (_, source) ->
        val metadata = listOfNotNull(source.filename, source.label).joinToString(" ")
        SourceSelectionPolicy.height(metadata) to source.audioLanguages
    }.mapIndexed { index, (_, source) -> source to index }
}

private val privateUri = Regex("""(?i)(?:magnet:\?|(?:https?|udp|file)://)\S+""")
private val privateHash = Regex("""(?i)(?<![a-z0-9])(?:[a-f0-9]{40,64}|[a-z2-7]{32})(?![a-z0-9])""")
private val privatePath = Regex("""(?<![\p{L}\d])(?:[A-Za-z]:[\\/]|/(?!/)[\w.-]+/|\\\\)\S*""")

/** Strip private locations and torrent identifiers from display-only text. */
internal fun publicSourceText(value: String, limit: Int): String =
    value.replace(privateUri, "").replace(privateHash, "").replace(privatePath, "")
        .filter { !it.isISOControl() || it == '\n' || it == '\t' }.take(limit).trim()

/** Reject private, reserved, documentation and multicast address ranges. */
internal fun isPublicAddress(address: InetAddress): Boolean {
    val b = address.address.map { it.toInt() and 255 }
    if (address is Inet4Address) {
        val a = b[0]
        val c = b[1]
        return !(a == 0 || a == 10 || a == 127 || a >= 224 ||
            (a == 100 && c in 64..127) || (a == 169 && c == 254) ||
            (a == 172 && c in 16..31) || (a == 192 && c == 168) ||
            (a == 192 && c == 0 && b[2] in setOf(0, 2)) ||
            (a == 192 && c == 88 && b[2] == 99) ||
            (a == 198 && c in 18..19) || (a == 198 && c == 51 && b[2] == 100) ||
            (a == 203 && c == 0 && b[2] == 113))
    }
    if (address is Inet6Address) {
        // Restrict to global unicast and omit special-purpose, 6to4 and documentation ranges.
        return (b[0] and 0xe0) == 0x20 &&
            !(b[0] == 0x20 && b[1] == 0x01 && b[2] in 0..1) &&
            !(b[0] == 0x20 && b[1] == 0x01 && b[2] == 0x0d && b[3] == 0xb8) &&
            !(b[0] == 0x20 && b[1] == 0x02) &&
            !(b[0] == 0x3f && b[1] == 0xff && (b[2] and 0xf0) == 0)
    }
    return false
}

// Provider base URLs are configured by the server. Validate every redirect as well.
private fun publicAddresses(host: String): List<InetAddress> {
    if (host.equals("localhost", true) || host.endsWith(".localhost", true) || host.endsWith(".local", true)) return emptyList()
    val resolved = runCatching { InetAddress.getAllByName(host).toList() }.getOrDefault(emptyList())
    return if (resolved.all(::isPublicAddress)) resolved else emptyList()
}

internal class RemoteProvider(
    catalogBase: String,
    streamsBase: String,
    private val usePublicTrackers: Boolean = publicTrackersEnabled(System.getenv("WEB_PUBLIC_TRACKERS")),
) : MediaProvider {
    private val catalog = validateBase(catalogBase)
    private val streams = validateBase(streamsBase)

    private fun validateBase(value: String): String {
        val uri = URI(value.trim().trimEnd('/'))
        require(uri.scheme.equals("https", true) && uri.host != null && uri.userInfo == null &&
            uri.rawQuery == null && uri.rawFragment == null) { "Provider URL must be an HTTPS base URL" }
        return uri.toString()
    }

    private fun get(base: String, path: String): String {
        var uri = URI(base + "/" + path)
        repeat(5) { attempt ->
            require(uri.scheme.equals("https", true) && uri.host != null && uri.userInfo == null &&
                (uri.port == -1 || uri.port == 443) && publicAddresses(uri.host.removeSurrounding("[", "]")).isNotEmpty()) {
                "Provider must use a public HTTPS host"
            }
            val connection = uri.toURL().openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15_000
            connection.readTimeout = 25_000
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("User-Agent", "PopcornTime-Web/1.0")
            try {
                val code = connection.responseCode
                if (code in setOf(301, 302, 303, 307, 308)) {
                    check(attempt < 4) { "Too many provider redirects" }
                    uri = uri.resolve(connection.getHeaderField("Location") ?: error("Missing redirect location"))
                } else {
                    check(code in 200..299) { "Provider returned HTTP $code" }
                    val limit = 8 * 1024 * 1024
                    val bytes = connection.inputStream.use { it.readNBytes(limit + 1) }
                    require(bytes.size <= limit) { "Provider response exceeds size limit" }
                    return bytes.toString(StandardCharsets.UTF_8)
                }
            } finally {
                connection.disconnect()
            }
        }
        error("Too many provider redirects")
    }

    override fun catalog(type: TitleType, search: String, page: Int): List<CatalogTitle> =
        CatalogCodec.catalog(get(catalog, CatalogPaths.catalog(type == TitleType.MOVIE, search, null, page)))

    override fun details(type: TitleType, id: String): CatalogTitle? =
        CatalogCodec.details(get(catalog, "meta/${type.apiName}/${CatalogPaths.encode(id)}.json"))

    override fun streams(type: TitleType, id: String): List<PlayableSource> =
        CatalogCodec.streams(get(streams, "stream/${type.apiName}/${CatalogPaths.encode(id)}.json"))
            // Rank before applying the work budget and retain different resolutions
            // and declared audio languages for the device's selection policy.
            .sortedWith(compareByDescending<StreamSource> {
                it.seeds?.takeIf { count -> count >= 0 } ?: labelEvidence(it.label).seeds ?: -1
            }.thenBy { it.location })
            .let { ranked -> diverseSources(ranked, MAX_PROVIDER_STREAMS) { source ->
                val metadata = listOfNotNull(source.filename, source.label).joinToString(" ")
                SourceSelectionPolicy.height(metadata) to source.audioLanguages.ifEmpty { labelEvidence(source.label).audio }
            } }.let { sources ->
                val budget = TrackerLookupBudget()
                sources.mapNotNull { it.playable(usePublicTrackers, lookupBudget = budget) }
            }
}

/** Explicit offline mode. Fixture paths must be regular files underneath the JSON's directory. */
internal class FixtureProvider(file: Path) : MediaProvider {
    private val root = file.toAbsolutePath().normalize().parent.toRealPath()
    private val data: JsonObject

    init {
        val path = file.toRealPath()
        require(path.startsWith(root) && Files.size(path) <= 8 * 1024 * 1024) { "Invalid fixture file" }
        data = json.parseToJsonElement(Files.readString(path)).jsonObject
    }

    override fun catalog(type: TitleType, search: String, page: Int): List<CatalogTitle> {
        val body = data["catalog"]?.jsonObject?.get(type.apiName) ?: return emptyList()
        return CatalogCodec.catalog(body.toString()).filter { it.title.contains(search, ignoreCase = true) }
            .drop((page - 1) * 50).take(50)
    }

    override fun details(type: TitleType, id: String): CatalogTitle? {
        val body = data["details"]?.jsonObject?.get("${type.apiName}:$id") ?: return null
        return CatalogCodec.details(body.toString())
    }

    override fun streams(type: TitleType, id: String): List<PlayableSource> {
        val body = data["streams"]?.jsonObject?.get("${type.apiName}:$id")?.jsonObject ?: return emptyList()
        val entries = body["streams"] as? JsonArray ?: return emptyList()
        val budget = TrackerLookupBudget()
        return entries.take(MAX_PROVIDER_STREAMS).mapNotNull { item ->
            val node = item as? JsonObject ?: return@mapNotNull null
            val metadata = CatalogCodec.streamSource(node, "")
            val torrent = (node["fixtureTorrent"] as? JsonPrimitive)?.contentOrNull
            if (torrent != null) {
                val path = fixturePath(torrent) ?: return@mapNotNull null
                if (!path.fileName.toString().endsWith(".torrent", true) || Files.size(path) > 16 * 1024 * 1024) {
                    return@mapNotNull null
                }
                val label = (node["title"] as? JsonPrimitive)?.contentOrNull ?: path.fileName.toString()
                return@mapNotNull metadata.copy(label = label).withMetadata(
                    PlayableSource(label, metadata.fileIndex, fixtureTorrent = path))
            }
            val name = (node["fixtureFile"] as? JsonPrimitive)?.contentOrNull
            if (name != null) {
                val path = fixturePath(name) ?: return@mapNotNull null
                val label = (node["title"] as? JsonPrimitive)?.contentOrNull ?: path.fileName.toString()
                metadata.copy(label = label).withMetadata(
                    PlayableSource(label, metadata.fileIndex, fixtureFile = path, filename = path.fileName.toString()))
            } else {
                CatalogCodec.streams(buildJsonObject { put("streams", JsonArray(listOf(item))) }.toString())
                    .firstOrNull()?.playable(lookupBudget = budget)
            }
        }
    }

    private fun fixturePath(name: String): Path? {
        val relative = runCatching { Path.of(name) }.getOrNull() ?: return null
        if (relative.isAbsolute) return null
        val path = runCatching { root.resolve(relative).normalize().toRealPath() }.getOrNull() ?: return null
        return path.takeIf { it.startsWith(root) && Files.isRegularFile(it) }
    }
}
