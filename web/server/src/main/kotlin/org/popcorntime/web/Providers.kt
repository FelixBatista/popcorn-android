package org.popcorntime.web

import kotlinx.serialization.json.*
import org.popcorntime.shared.CatalogCodec
import org.popcorntime.shared.CatalogPaths
import org.popcorntime.shared.CatalogTitle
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

internal val json = Json { ignoreUnknownKeys = true }

internal data class PlayableSource(
    val label: String,
    val fileIndex: Int? = null,
    val magnet: String? = null,
    val fixtureFile: Path? = null,
    val fixtureTorrent: Path? = null,
    val filename: String? = null,
)

internal interface MediaProvider {
    fun catalog(type: TitleType, search: String, page: Int): List<CatalogTitle>
    fun details(type: TitleType, id: String): CatalogTitle?
    fun streams(type: TitleType, id: String): List<PlayableSource>
}

internal fun StreamSource.playable(): PlayableSource? =
    normalizeMagnet(location)?.let { PlayableSource(label, fileIndex, magnet = it, filename = filename) }

/** Only retain torrent identifiers and public trackers. Discard external seed URLs and other extensions. */
internal fun normalizeMagnet(raw: String): String? {
    if (raw.length !in 10..8192 || !raw.startsWith("magnet:?", ignoreCase = true)) return null
    val pairs = try {
        raw.substringAfter('?').split('&').take(100).map {
            val key = URLDecoder.decode(it.substringBefore('='), StandardCharsets.UTF_8)
            val value = URLDecoder.decode(it.substringAfter('=', ""), StandardCharsets.UTF_8)
            key to value
        }
    } catch (_: IllegalArgumentException) { return null }
    val hash = pairs.firstOrNull { (key, value) ->
        key.equals("xt", true) && value.matches(Regex("urn:btih:(?:[a-fA-F0-9]{40}|[a-zA-Z2-7]{32})", RegexOption.IGNORE_CASE))
    }?.second ?: return null
    fun encode(value: String) = java.net.URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20")
    return buildString {
        append("magnet:?xt=").append(hash)
        pairs.firstOrNull { it.first.equals("dn", true) }?.second?.take(256)?.let { append("&dn=").append(encode(it)) }
        pairs.filter { it.first.equals("tr", true) }.take(12).forEach { (_, tracker) ->
            val uri = runCatching { URI(tracker) }.getOrNull()
            val scheme = uri?.scheme?.lowercase()
            if (uri != null && scheme in setOf("udp", "http", "https") &&
                uri.host != null && uri.userInfo == null && uri.rawFragment == null &&
                (uri.port in 1..65535 || (uri.port == -1 && scheme != "udp"))) {
                val host = uri.host.removeSurrounding("[", "]")
                val addresses = publicAddresses(host)
                val address = addresses.firstOrNull { it is Inet4Address } ?: addresses.firstOrNull()
                // A hostname cannot be pinned for TLS without changing its certificate identity.
                val numericHost = host.contains(':') || host.matches(Regex("[0-9.]+"))
                if (address != null && (scheme != "https" || numericHost)) {
                    val literal = if (address is Inet6Address) "[${address.hostAddress}]" else address.hostAddress
                    val pinned = buildString {
                        append(uri.scheme.lowercase()).append("://").append(literal)
                        if (uri.port != -1) append(':').append(uri.port)
                        append(uri.rawPath.orEmpty())
                        uri.rawQuery?.let { append('?').append(it) }
                    }
                    append("&tr=").append(encode(pinned))
                }
            }
        }
    }
}

private val hostCache = object : LinkedHashMap<String, Pair<Long, List<InetAddress>>>(128, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, List<InetAddress>>>): Boolean = size > 512
}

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

/** Cache DNS results and pin tracker destinations to validated public addresses. */
private fun publicAddresses(host: String): List<InetAddress> {
    if (host.equals("localhost", true) || host.endsWith(".localhost", true) || host.endsWith(".local", true)) return emptyList()
    val now = System.currentTimeMillis()
    synchronized(hostCache) {
        hostCache[host.lowercase()]?.takeIf { now - it.first < 60_000 }?.let { return it.second }
    }
    val resolved = runCatching { InetAddress.getAllByName(host).toList() }.getOrDefault(emptyList())
    val addresses = if (resolved.all(::isPublicAddress)) resolved else emptyList()
    synchronized(hostCache) { hostCache[host.lowercase()] = now to addresses }
    return addresses
}

internal class RemoteProvider(catalogBase: String, streamsBase: String) : MediaProvider {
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
            .take(200).mapNotNull { it.playable() }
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
        return entries.mapNotNull { item ->
            val node = item as? JsonObject ?: return@mapNotNull null
            val torrent = (node["fixtureTorrent"] as? JsonPrimitive)?.contentOrNull
            if (torrent != null) {
                val path = fixturePath(torrent) ?: return@mapNotNull null
                if (!path.fileName.toString().endsWith(".torrent", true) || Files.size(path) > 16 * 1024 * 1024) {
                    return@mapNotNull null
                }
                val label = (node["title"] as? JsonPrimitive)?.contentOrNull ?: path.fileName.toString()
                return@mapNotNull PlayableSource(label, fixtureTorrent = path)
            }
            val name = (node["fixtureFile"] as? JsonPrimitive)?.contentOrNull
            if (name != null) {
                val path = fixturePath(name) ?: return@mapNotNull null
                val label = (node["title"] as? JsonPrimitive)?.contentOrNull ?: path.fileName.toString()
                PlayableSource(label, fixtureFile = path, filename = path.fileName.toString())
            } else {
                CatalogCodec.streams(buildJsonObject { put("streams", JsonArray(listOf(item))) }.toString())
                    .firstOrNull()?.playable()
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
