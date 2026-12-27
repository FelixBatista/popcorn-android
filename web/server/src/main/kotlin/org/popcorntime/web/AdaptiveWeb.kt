package org.popcorntime.web

import kotlinx.serialization.json.*
import org.popcorntime.shared.AdaptivePlayback
import org.popcorntime.shared.AdaptiveProfile
import org.popcorntime.shared.DecodeLimit
import org.popcorntime.shared.SourceOption
import org.popcorntime.shared.SourceSelectionPolicy
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The HTTP sample measures the server's Internet connection. The browser measures
 * its separate connection to this server. Neither measurement guarantees torrent speed.
 */
internal class AdaptiveWeb(
    private val dataDirectory: Path?,
    private val speedTestEnabled: Boolean = !System.getenv("PLAYBACK_SPEED_TEST").orEmpty().equals("off", true),
) : AutoCloseable {
    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread(task, "playback-speed-test").apply { isDaemon = true }
    }
    private var lastAttempt: Long? = null
    private var measuredAt: Long? = null
    private var bandwidth: Long? = null
    private var testing = false

    @Synchronized fun status(start: Boolean, refresh: Boolean): JsonObject {
        val now = System.currentTimeMillis()
        val previous = lastAttempt
        val interval = if (refresh) TimeUnit.MINUTES.toMillis(1) else TimeUnit.MINUTES.toMillis(15)
        if (start && speedTestEnabled && !testing && (previous == null || now - previous >= interval)) {
            testing = true
            lastAttempt = now
            worker.execute {
                val result = runCatching { measureInternet() }.getOrNull()
                synchronized(this) {
                    if (result != null) {
                        bandwidth = result
                        measuredAt = System.currentTimeMillis()
                    } else if (measuredAt != null && System.currentTimeMillis() - measuredAt!! > TimeUnit.MINUTES.toMillis(15)) {
                        bandwidth = null
                        measuredAt = null
                    }
                    testing = false
                }
            }
        }
        val fresh = measuredAt?.let { now - it <= TimeUnit.MINUTES.toMillis(15) } == true
        val disk = dataDirectory?.let { path ->
            runCatching {
                val existing = generateSequence(path.toAbsolutePath()) { it.parent }.firstOrNull { Files.exists(it) }
                existing?.toFile()?.usableSpace
            }.getOrNull()
        }
        return buildJsonObject {
            put("bandwidthKbps", if (fresh) bandwidth?.let { JsonPrimitive(it) } ?: JsonNull else JsonNull)
            put("measuredAt", if (fresh) measuredAt?.let { JsonPrimitive(it) } ?: JsonNull else JsonNull)
            put("origin", if (fresh && bandwidth != null) "probe" else "unknown")
            put("testing", testing)
            put("enabled", speedTestEnabled)
            put("freeBytes", disk?.let { JsonPrimitive(it) } ?: JsonNull)
        }
    }

    private fun measureInternet(): Long? {
        // Each request is bounded, redirects are never followed, and no user data is sent.
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(1500)
        val samples = mutableListOf<Long>()
        repeat(3) {
            if (System.nanoTime() >= deadline) return@repeat
            val connection = URI("https://speed.cloudflare.com/__down?bytes=262144").toURL().openConnection() as HttpURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 500
                connection.readTimeout = 500
                connection.useCaches = false
                connection.setRequestProperty("Accept-Encoding", "identity")
                if (connection.responseCode != 200) return@repeat
                val start = System.nanoTime()
                var count = 0
                val buffer = ByteArray(16 * 1024)
                connection.inputStream.use { input ->
                    while (count < 262144 && System.nanoTime() < deadline) {
                        val n = input.read(buffer, 0, minOf(buffer.size, 262144 - count))
                        if (n < 0) break
                        count += n
                    }
                }
                val elapsed = System.nanoTime() - start
                if (count == 262144 && elapsed > 0) {
                    // bits / milliseconds = kilobits per second.
                    samples.add((count * 8.0 * 1_000_000 / elapsed).toLong().coerceIn(1, 10_000_000))
                }
            } catch (_: Exception) {
                // A failed probe leaves the profile unknown and never blocks the catalog.
            } finally {
                connection.disconnect()
            }
        }
        return samples.sorted().takeIf { it.size >= 2 }?.let { it[it.size / 2] }
    }

    override fun close() { worker.shutdownNow() }
}

internal fun adaptiveResponse(body: JsonObject, registry: SourceRegistry): JsonObject {
    val profile = body["profile"] as? JsonObject ?: throw ApiException(400, "Perfil ausente.")
    fun number(key: String, max: Long, min: Long = 1): Long? {
        val element = profile[key] ?: return null
        if (element == JsonNull) return null
        val value = (element as? JsonPrimitive)?.longOrNull?.takeIf { it in min..max }
            ?: throw ApiException(400, "Perfil inválido.")
        return value
    }
    fun text(key: String): String? {
        val element = profile[key] ?: return null
        if (element == JsonNull) return null
        val value = (element as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            ?: throw ApiException(400, "Perfil inválido.")
        if (value.length > 64) throw ApiException(400, "Perfil inválido.")
        return value.takeIf { it.isNotBlank() }
    }
    val codecs = profile["supportedCodecs"]?.takeUnless { it == JsonNull }?.let { value ->
        val list = value as? JsonArray ?: throw ApiException(400, "Codecs inválidos.")
        if (list.size > 4) throw ApiException(400, "Codecs inválidos.")
        list.map { item ->
            (item as? JsonPrimitive)?.contentOrNull?.lowercase()?.takeIf { it in setOf("avc", "hevc", "vp9", "av1") }
                ?: throw ApiException(400, "Codecs inválidos.")
        }.toSet()
    }
    val decodeLimits = profile["decodeLimits"]?.takeUnless { it == JsonNull }?.let { value ->
        val limits = value as? JsonObject ?: throw ApiException(400, "Decodificadores inválidos.")
        if (limits.size > 4) throw ApiException(400, "Decodificadores inválidos.")
        limits.map { (codec, item) ->
            if (codec !in setOf("avc", "hevc", "vp9", "av1")) throw ApiException(400, "Codec inválido.")
            val limit = item as? JsonObject ?: throw ApiException(400, "Decodificador inválido.")
            fun integer(key: String, max: Int): Int? {
                val raw = limit[key]?.takeUnless { it == JsonNull } ?: return null
                return (raw as? JsonPrimitive)?.intOrNull?.takeIf { it in 1..max }
                    ?: throw ApiException(400, "Limite de decodificação inválido.")
            }
            fun boolean(key: String): Boolean? {
                val raw = limit[key]?.takeUnless { it == JsonNull } ?: return null
                return (raw as? JsonPrimitive)?.booleanOrNull
                    ?: throw ApiException(400, "Limite de decodificação inválido.")
            }
            val fps = limit["maxFps"]?.takeUnless { it == JsonNull }?.let { raw ->
                (raw as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() && it > 0 && it <= 1000 }
                    ?: throw ApiException(400, "Taxa de quadros inválida.")
            }
            codec to DecodeLimit(maxHeight = integer("maxHeight", 4320), maxFps = fps,
                maxBitDepth = integer("maxBitDepth", 16), hardwareAccelerated = boolean("hardwareAccelerated"),
                hdrSupported = boolean("hdrSupported"))
        }.toMap()
    }
    val override = number("overrideHeight", 4320)?.toInt()
    if (override != null && override !in setOf(360, 480, 720, 1080, 1440, 2160, 4320)) {
        throw ApiException(400, "Resolução inválida.")
    }
    val environment = AdaptiveProfile(
        screenHeight = number("screenHeight", 32768)?.toInt(),
        bandwidthKbps = number("bandwidthKbps", 10_000_000, 0),
        ramMb = number("ramMb", 1_048_576),
        freeBytes = number("freeBytes", Long.MAX_VALUE, 0),
        supportedCodecs = codecs,
        preferredAudio = text("preferredAudio"),
        originalLanguage = text("originalLanguage"),
        overrideHeight = override,
        decodeLimits = decodeLimits,
    )
    val ids = body["sourceIds"] as? JsonArray ?: throw ApiException(400, "Fontes ausentes.")
    if (ids.size > 1024) throw ApiException(400, "Fontes demais.")
    val options = ids.map { value ->
        val id = (value as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            ?.takeIf { it.matches(Regex("[a-f0-9-]{36}")) } ?: throw ApiException(400, "Fonte inválida.")
        id to registry.get(id)
    }.distinctBy { it.first }.map { (id, source) ->
        val metadata = listOfNotNull(source.filename, source.label).joinToString(" ")
        val fps = Regex("""(?i)(?:^|[^0-9])([1-9][0-9]?(?:\.[0-9]{1,3})?)\s*fps(?:[^a-z0-9]|$)""")
            .find(metadata)?.groupValues?.get(1)?.toDoubleOrNull()
        val depth = Regex("""(?i)(?:^|[^a-z0-9])(8|10|12)[ ._-]*bit(?:[^a-z0-9]|$)""")
            .find(metadata)?.groupValues?.get(1)?.toIntOrNull()
        val hdr = if (Regex("""(?i)(?:^|[^a-z0-9])(?:hdr10\+?|hdr|dolby[ ._-]*vision)(?:[^a-z0-9]|$)""")
                .containsMatchIn(metadata)) true else null
        SourceOption(id = id, height = SourceSelectionPolicy.height(metadata),
            sizeBytes = source.sizeBytes, durationMs = source.durationMs, bitrateKbps = source.bitrateKbps,
            seeds = source.seeds, codec = SourceSelectionPolicy.codec(metadata),
            audioLanguages = if (source.audioEvidence == "unknown") emptySet() else source.audioLanguages,
            subtitleLanguages = source.subtitleLanguages, torrentId = id, fileIndex = source.fileIndex,
            audioHints = source.languageHints, fps = fps, bitDepth = depth, hdr = hdr)
    }
    val decision = AdaptivePlayback.decide(options, environment)
    return buildJsonObject {
        put("ceiling", decision.ceiling)
        put("warningCeiling", AdaptivePlayback.warningCeiling(environment))
        put("height", decision.height?.let { JsonPrimitive(it) } ?: JsonNull)
        put("sourceId", decision.source?.id?.let { JsonPrimitive(it) } ?: JsonNull)
        putJsonArray("orderedIds") { decision.ordered.forEach { add(it.id) } }
        putJsonArray("compatibleIds") { decision.compatible.forEach { add(it.id) } }
        put("confidence", decision.confidence)
        put("reason", decision.reason)
    }
}
