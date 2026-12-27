package org.popcorntime.web

import com.sun.net.httpserver.HttpExchange
import kotlinx.serialization.json.*
import org.popcorntime.shared.CatalogTitle
import org.popcorntime.shared.HttpByteRange
import org.popcorntime.shared.LanguageCodes
import org.popcorntime.shared.TitleType
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.NetworkInterface
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.io.RandomAccessFile
import java.util.Locale
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

internal class HttpApp(
    private val provider: MediaProvider,
    private val sources: SourceRegistry,
    private val sessions: Sessions,
    private val webRoot: Path?,
    extraHosts: String,
    private val adaptive: AdaptiveWeb = AdaptiveWeb(null),
) {
    // Keep pending media requests from occupying the entire HTTP executor.
    private val pendingVideoRequests = Semaphore(8)
    private val pendingProbes = Semaphore(4)
    private val allowedHosts: Set<String> = buildSet {
        add("localhost")
        add("127.0.0.1")
        add("::1")
        runCatching { InetAddress.getLocalHost().hostName.lowercase(Locale.ROOT) }.getOrNull()?.let(::add)
        runCatching {
            NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }
                .map { it.hostAddress.substringBefore('%').lowercase(Locale.ROOT) }
        }.getOrDefault(emptyList()).forEach(::add)
        extraHosts.split(',').map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }.forEach(::add)
    }

    private fun hostName(uri: URI): String? = uri.host?.removeSurrounding("[", "]")?.lowercase(Locale.ROOT)

    /** Host allowlisting blocks DNS rebinding. Mutating requests also require a same-origin browser context. */
    private fun validateRequest(exchange: HttpExchange) {
        if (!isTrustedPeer(exchange.remoteAddress.address)) throw ApiException(403, "Rede não permitida.")
        val rawHost = exchange.requestHeaders.getFirst("Host") ?: throw ApiException(400, "Host ausente.")
        if (rawHost.length > 255 || rawHost.contains(',') || rawHost.contains('@')) throw ApiException(403, "Host inválido.")
        val hostUri = runCatching { URI("http://$rawHost") }.getOrNull()
            ?: throw ApiException(403, "Host inválido.")
        if (hostName(hostUri) !in allowedHosts || hostUri.rawPath.isNotEmpty() ||
            hostUri.rawQuery != null || hostUri.rawFragment != null) throw ApiException(403, "Host não permitido.")
        val fetchSite = exchange.requestHeaders.getFirst("Sec-Fetch-Site")
        val documentNavigation = exchange.requestMethod in setOf("GET", "HEAD") &&
            exchange.requestURI.rawPath in setOf("/", "/index.html") &&
            exchange.requestHeaders.getFirst("Sec-Fetch-Mode") == "navigate" &&
            exchange.requestHeaders.getFirst("Sec-Fetch-Dest") == "document"
        if (fetchSite != null && fetchSite.lowercase(Locale.ROOT) !in setOf("same-origin", "none") && !documentNavigation) {
            throw ApiException(403, "Origem não permitida.")
        }
        exchange.requestHeaders.getFirst("Origin")?.let { origin ->
            val uri = runCatching { URI(origin) }.getOrNull()
            if (uri == null || uri.scheme != "http" || hostName(uri) != hostName(hostUri) ||
                (if (uri.port < 0) 80 else uri.port) != (if (hostUri.port < 0) 80 else hostUri.port) ||
                uri.rawPath.isNotEmpty() || uri.rawQuery != null || uri.rawFragment != null) {
                throw ApiException(403, "Origem não permitida.")
            }
        }
    }

    /** Restrict wildcard listeners to private LAN, loopback, link-local and Tailscale addresses. */
    private fun isTrustedPeer(address: InetAddress?): Boolean {
        if (address == null || address.isAnyLocalAddress || address.isMulticastAddress) return false
        if (address.isLoopbackAddress || address.isLinkLocalAddress) return true
        val bytes = address.address
        if (address is Inet4Address) {
            val first = bytes[0].toInt() and 255
            val second = bytes[1].toInt() and 255
            return address.isSiteLocalAddress || (first == 100 && second in 64..127)
        }
        return address is Inet6Address && (bytes[0].toInt() and 0xfe) == 0xfc
    }

    fun handle(exchange: HttpExchange) {
        val headers = exchange.responseHeaders
        headers.set("X-Content-Type-Options", "nosniff")
        headers.set("X-Frame-Options", "DENY")
        headers.set("Referrer-Policy", "no-referrer")
        headers.set("Permissions-Policy", "camera=(), microphone=(), geolocation=()")
        headers.set("Content-Security-Policy", "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' https: data: blob:; media-src 'self' http: https: blob:; connect-src 'self'; object-src 'none'; base-uri 'self'; frame-ancestors 'none'")
        try {
            validateRequest(exchange)
            val path = exchange.requestURI.rawPath
            if (path.length > 512 || exchange.requestURI.rawQuery.orEmpty().length > 4096) throw ApiException(400, "Requisição muito longa.")
            when (path) {
                "/api/health" -> {
                    method(exchange, "GET")
                    sendJson(exchange, 200, buildJsonObject { put("status", "ok") })
                }
                "/api/probe" -> {
                    method(exchange, "GET")
                    val bytes = query(exchange)["bytes"]?.toIntOrNull()?.takeIf { it in 1..262144 }
                        ?: throw ApiException(400, "Tamanho de teste inválido.")
                    if (!pendingProbes.tryAcquire()) throw ApiException(503, "Teste de conexão ocupado.")
                    try {
                        val payload = ByteArray(bytes)
                        java.util.concurrent.ThreadLocalRandom.current().nextBytes(payload)
                        exchange.responseHeaders.set("Content-Type", "application/octet-stream")
                        exchange.responseHeaders.set("Cache-Control", "no-store")
                        exchange.sendResponseHeaders(200, bytes.toLong())
                        exchange.responseBody.use { it.write(payload) }
                    } finally {
                        pendingProbes.release()
                    }
                }
                "/api/adaptive/status" -> {
                    method(exchange, "GET")
                    val params = query(exchange)
                    sendJson(exchange, 200, adaptive.status(params["probe"] != "off", params["refresh"] == "1"))
                }
                "/api/adaptive" -> {
                    method(exchange, "POST")
                    sendJson(exchange, 200, adaptiveResponse(body(exchange, 65_536), sources))
                }
                "/api/catalog" -> {
                    method(exchange, "GET")
                    val query = query(exchange)
                    val type = type(query)
                    val search = query["search"].orEmpty().trim()
                    if (search.length > 200) throw ApiException(400, "Busca muito longa.")
                    val page = query["page"]?.toIntOrNull() ?: if ("page" in query) 0 else 1
                    if (page !in 1..1000) throw ApiException(400, "Página inválida.")
                    val titles = upstream { provider.catalog(type, search, page) }
                    sendJson(exchange, 200, buildJsonObject { put("titles", JsonArray(titles.map(::titleJson))) })
                }
                "/api/details" -> {
                    method(exchange, "GET")
                    val query = query(exchange)
                    val title = upstream { provider.details(type(query), id(query)) }
                        ?: throw ApiException(404, "Título não encontrado.")
                    sendJson(exchange, 200, buildJsonObject { put("title", titleJson(title, episodes = true)) })
                }
                "/api/streams" -> {
                    method(exchange, "GET")
                    val query = query(exchange)
                    val found = upstream { provider.streams(type(query), id(query)) }
                    val entries = prepareSources(found).map { (source, selectionOrder) ->
                        val id = sources.add(source)
                        buildJsonObject {
                            put("id", id)
                            put("label", publicSourceText(source.label, 1000).ifEmpty { "Fonte" })
                            source.filename?.let { publicSourceText(it, 1024) }?.takeIf { it.isNotBlank() }
                                ?.let { put("filename", it) }
                            source.fileIndex?.let { put("fileIndex", it) }
                            source.seeds?.takeIf { it >= 0 }?.let { put("seeds", it) }
                            fun languageArray(key: String, values: Set<String>) {
                                putJsonArray(key) {
                                    values.asSequence().mapNotNull(LanguageCodes::normalize).distinct()
                                        .take(16).forEach { add(it) }
                                }
                            }
                            languageArray("audioLanguages", source.audioLanguages)
                            put("audioEvidence", source.audioEvidence)
                            languageArray("languageHints", source.languageHints)
                            languageArray("subtitleLanguages", source.subtitleLanguages)
                            source.sizeBytes?.takeIf { it > 0 }?.let { put("sizeBytes", it) }
                            source.durationMs?.takeIf { it > 0 }?.let { put("durationMs", it) }
                            source.bitrateKbps?.takeIf { it > 0 }?.let { put("bitrateKbps", it) }
                            put("selectionOrder", selectionOrder)
                        }
                    }
                    sendJson(exchange, 200, buildJsonObject { put("streams", JsonArray(entries)) })
                }
                "/api/sources" -> {
                    method(exchange, "POST")
                    val body = body(exchange)
                    val location = (body["location"] as? JsonPrimitive)?.contentOrNull
                        ?: throw ApiException(400, "Magnet ausente.")
                    val magnet = normalizeMagnet(location) ?: throw ApiException(400, "Magnet inválido.")
                    val index = body["fileIndex"]?.let {
                        (it as? JsonPrimitive)?.intOrNull?.takeIf { n -> n in 0..10000 }
                            ?: throw ApiException(400, "Índice de arquivo inválido.")
                    }
                    val sourceId = sources.add(PlayableSource("Magnet", index, magnet))
                    sendJson(exchange, 200, buildJsonObject { put("sourceId", sourceId) })
                }
                "/api/play" -> {
                    method(exchange, "POST")
                    val request = body(exchange)
                    val attempt = optionalAttempt(request)
                    val session = sessions.start(sources.get(string(request, "sourceId")), attempt)
                    try {
                        sendJson(exchange, 200, buildJsonObject {
                            put("sessionId", session.id)
                            put("url", "/api/video/${session.id}")
                        })
                    } catch (e: Exception) {
                        // A failed response must never leave an unreachable native session running.
                        sessions.stop(session.id)
                        throw e
                    }
                }
                "/api/session" -> {
                    method(exchange, "GET")
                    val snapshot = sessions.get(query(exchange)["sessionId"].orEmpty()).snapshot()
                    sendJson(exchange, 200, buildJsonObject {
                        put("state", snapshot.state)
                        put("progress", snapshot.progress)
                        put("phase", snapshot.phase)
                        put("elapsedMs", snapshot.elapsedMs)
                        put("stalledMs", snapshot.stalledMs)
                        snapshot.error?.let { put("error", it) }
                        put("errorCode", snapshot.errorCode?.let { JsonPrimitive(it) } ?: JsonNull)
                        snapshot.discovery?.let { discovery ->
                            val details = buildJsonObject {
                                discovery.peers?.let { put("peers", it) }
                                discovery.dhtRunning?.let { put("dhtRunning", it) }
                                discovery.dhtNodes?.let { put("dhtNodes", it) }
                                discovery.trackersAccepted?.let { put("trackersAccepted", it) }
                                discovery.trackerReplies?.let { put("trackerReplies", it) }
                                discovery.trackerErrors?.let { put("trackerErrors", it) }
                                discovery.trackerPeers?.let { put("trackerPeers", it) }
                                discovery.seeds?.let { put("seeds", it) }
                                discovery.payloadBytes?.let { put("payloadBytes", it) }
                                discovery.payloadRate?.let { put("payloadRate", it) }
                            }
                            if (details.isNotEmpty()) put("discovery", details)
                        }
                    })
                }
                "/api/stop" -> {
                    method(exchange, "POST")
                    val request = body(exchange)
                    val attempt = optionalAttempt(request)
                    if (attempt != null) {
                        if ("sessionId" in request) throw ApiException(400, "Informe uma tentativa ou uma sessão.")
                        sessions.stopAttempt(attempt)
                    } else {
                        sessions.stop(string(request, "sessionId"))
                    }
                    sendJson(exchange, 200, buildJsonObject { put("ok", true) })
                }
                else -> {
                    if (path.startsWith("/api/video/")) {
                        if (exchange.requestMethod !in setOf("GET", "HEAD")) throw ApiException(405, "Método não permitido.")
                        val sessionId = path.removePrefix("/api/video/")
                        if (!sessionId.matches(Regex("[a-f0-9-]{36}"))) throw ApiException(404, "Sessão inexistente.")
                        val session = sessions.get(sessionId)
                        if (!session.beginRequest()) throw ApiException(404, "Sessão encerrada.")
                        try {
                            if (session.state == "preparing") {
                                if (!pendingVideoRequests.tryAcquire()) throw ApiException(503, "Servidor ocupado.")
                                try {
                                    session.awaitReady(180, TimeUnit.SECONDS)
                                } finally {
                                    pendingVideoRequests.release()
                                }
                            }
                            if (session.stopped.count == 0L) throw ApiException(404, "Sessão encerrada.")
                            if (session.state == "error") throw ApiException(503, session.error ?: "Mídia indisponível.")
                            if (session.state != "ready") throw ApiException(504, "A mídia demorou para ficar disponível.")
                            if (session.source.fixtureFile != null) {
                                val reader = session.registerReader { exchange.close() }
                                    ?: throw ApiException(404, "Sessão encerrada.")
                                try { serveFile(exchange, session.source.fixtureFile) }
                                finally { reader.close() }
                            } else serveTorrent(exchange, session)
                        } finally {
                            session.endRequest()
                        }
                    } else if (path.startsWith("/api/")) throw ApiException(404, "Rota inexistente.")
                    else serveStatic(exchange, path)
                }
            }
        } catch (e: ApiException) {
            runCatching { sendJson(exchange, e.status, buildJsonObject { put("error", e.message) }) }
        } catch (e: Exception) {
            System.err.println("Falha na requisição: ${e.javaClass.simpleName}")
            runCatching { sendJson(exchange, 500, buildJsonObject { put("error", "Falha interna do servidor.") }) }
        } finally {
            exchange.close()
        }
    }

    private inline fun <T> upstream(block: () -> T): T = try {
        block()
    } catch (e: ApiException) {
        throw e
    } catch (e: Exception) {
        System.err.println("Falha no provedor: ${e.javaClass.simpleName}")
        throw ApiException(502, "O provedor está indisponível. Tente novamente.")
    }

    private fun method(exchange: HttpExchange, expected: String) {
        if (exchange.requestMethod != expected) throw ApiException(405, "Método não permitido.")
    }

    private fun query(exchange: HttpExchange): Map<String, String> {
        val raw = exchange.requestURI.rawQuery ?: return emptyMap()
        return try {
            raw.split('&').associate {
                URLDecoder.decode(it.substringBefore('='), StandardCharsets.UTF_8) to
                    URLDecoder.decode(it.substringAfter('=', ""), StandardCharsets.UTF_8)
            }
        } catch (_: IllegalArgumentException) { throw ApiException(400, "Consulta inválida.") }
    }

    private fun type(query: Map<String, String>): TitleType = when (query["type"]) {
        "movie" -> TitleType.MOVIE
        "series" -> TitleType.SERIES
        else -> throw ApiException(400, "Tipo inválido.")
    }

    private fun id(query: Map<String, String>): String {
        val value = query["id"].orEmpty()
        if (!value.matches(Regex("[a-zA-Z0-9][a-zA-Z0-9:_-]{0,255}"))) throw ApiException(400, "Identificador inválido.")
        return value
    }

    private fun body(exchange: HttpExchange, limit: Int = 16_384): JsonObject {
        val contentType = exchange.requestHeaders.getFirst("Content-Type").orEmpty().substringBefore(';').trim()
        if (!contentType.equals("application/json", true)) throw ApiException(415, "Envie JSON.")
        val bytes = exchange.requestBody.readNBytes(limit + 1)
        if (bytes.size > limit) throw ApiException(413, "Corpo muito grande.")
        return try { json.parseToJsonElement(bytes.toString(StandardCharsets.UTF_8)).jsonObject }
        catch (_: Exception) { throw ApiException(400, "JSON inválido.") }
    }

    private fun optionalAttempt(body: JsonObject): String? {
        val value = body["attemptId"] ?: return null
        val token = (value as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            ?: throw ApiException(400, "Identificador de tentativa inválido.")
        return normalizeAttemptId(token)
    }

    private fun string(body: JsonObject, key: String): String {
        val value = (body[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
        if (!value.matches(Regex("[a-f0-9-]{36}"))) throw ApiException(400, "Identificador inválido.")
        return value
    }

    private fun titleJson(title: CatalogTitle, episodes: Boolean = false): JsonObject = buildJsonObject {
        put("id", title.id)
        put("type", title.type.apiName)
        put("title", title.title)
        put("description", title.description)
        put("poster", title.poster)
        put("year", title.year)
        if (title.background.isNotEmpty()) put("background", title.background)
        if (title.genres.isNotEmpty()) putJsonArray("genres") { title.genres.forEach { add(it) } }
        if (title.runtime.isNotEmpty()) put("runtime", title.runtime)
        LanguageCodes.normalize(title.originalLanguage)?.let { put("originalLanguage", it) }
        if (episodes) put("episodes", JsonArray(title.episodes.map {
            buildJsonObject {
                put("id", it.id)
                put("season", it.season)
                put("number", it.number)
                put("title", it.title)
            }
        }))
    }

    private fun sendJson(exchange: HttpExchange, status: Int, body: JsonElement) {
        val bytes = body.toString().toByteArray(StandardCharsets.UTF_8)
        exchange.responseHeaders.set("Content-Type", "application/json; charset=utf-8")
        exchange.responseHeaders.set("Cache-Control", "no-store")
        exchange.sendResponseHeaders(status, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    private fun contentType(path: Path): String = when (path.fileName.toString().substringAfterLast('.', "").lowercase(Locale.ROOT)) {
        "mp4", "m4v" -> "video/mp4"
        "webm" -> "video/webm"
        "mkv" -> "video/x-matroska"
        "mov" -> "video/quicktime"
        "ts" -> "video/mp2t"
        "avi" -> "video/x-msvideo"
        "mpeg", "mpg" -> "video/mpeg"
        else -> "application/octet-stream"
    }

    private fun serveFile(exchange: HttpExchange, file: Path) {
        val size = Files.size(file)
        val range = exchange.requestHeaders.getFirst("Range")
        val parsed = range?.let { HttpByteRange.parse(it, size) }
        if (size <= 0 || (range != null && parsed == null)) {
            exchange.responseHeaders.set("Content-Range", "bytes */$size")
            exchange.sendResponseHeaders(416, -1)
            return
        }
        val start = parsed?.start ?: 0L
        val end = parsed?.endInclusive ?: size - 1
        val length = end - start + 1
        exchange.responseHeaders.set("Accept-Ranges", "bytes")
        exchange.responseHeaders.set("Content-Type", contentType(file))
        exchange.responseHeaders.set("Content-Length", length.toString())
        if (range != null) exchange.responseHeaders.set("Content-Range", "bytes $start-$end/$size")
        val status = if (range == null) 200 else 206
        if (exchange.requestMethod == "HEAD") {
            exchange.sendResponseHeaders(status, -1)
            return
        }
        exchange.sendResponseHeaders(status, length)
        RandomAccessFile(file.toFile(), "r").use { input ->
            input.seek(start)
            exchange.responseBody.use { output ->
                val buffer = ByteArray(64 * 1024)
                var remaining = length
                while (remaining > 0) {
                    val count = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                    if (count < 0) break
                    output.write(buffer, 0, count)
                    remaining -= count
                }
            }
        }
    }

    /** The upstream address is produced by DesktopTorrent on loopback, never supplied by a client. */
    private fun serveTorrent(exchange: HttpExchange, session: PlaybackSession) {
        val upstream = session.upstream ?: throw ApiException(503, "Mídia indisponível.")
        val range = exchange.requestHeaders.getFirst("Range")
        val connection = URI(upstream).toURL().openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 10_000
        // The loopback torrent reader may wait up to 90 seconds for a piece.
        connection.readTimeout = 100_000
        connection.requestMethod = exchange.requestMethod
        // Let the range server return 416 with the known media length for malformed ranges.
        range?.let { connection.setRequestProperty("Range", if (it.length <= 128) it else "bytes=invalid") }
        val reader = session.registerReader {
            connection.disconnect()
            exchange.close()
        } ?: throw ApiException(404, "Sessão encerrada.")
        try {
            val status = connection.responseCode
            if (status !in setOf(200, 206, 416)) throw ApiException(502, "Falha na leitura da mídia.")
            exchange.responseHeaders.set("Content-Type", session.mediaPath?.let(::contentType) ?: "application/octet-stream")
            exchange.responseHeaders.set("Accept-Ranges", "bytes")
            connection.getHeaderField("Content-Range")?.let { exchange.responseHeaders.set("Content-Range", it) }
            val length = connection.getHeaderFieldLong("Content-Length", -1)
            if (length >= 0) exchange.responseHeaders.set("Content-Length", length.toString())
            if (exchange.requestMethod == "HEAD" || status == 416) {
                exchange.sendResponseHeaders(status, -1)
                return
            }
            exchange.sendResponseHeaders(status, if (length >= 0) length else 0)
            connection.inputStream.use { input -> exchange.responseBody.use { output -> input.copyTo(output, 64 * 1024) } }
        } finally {
            reader.close()
            connection.disconnect()
        }
    }

    private fun serveStatic(exchange: HttpExchange, rawPath: String) {
        if (exchange.requestMethod !in setOf("GET", "HEAD")) throw ApiException(405, "Método não permitido.")
        val path = if (rawPath == "/") "index.html" else rawPath.removePrefix("/")
        if (!path.matches(Regex("[a-zA-Z0-9_./-]+")) || path.contains("..") || path.contains("//") ||
            !(path in setOf("index.html", "styles.css", "app.js", "adaptive.js") || path.startsWith("assets/"))) {
            throw ApiException(404, "Arquivo inexistente.")
        }
        val type = when (path.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
            "html" -> "text/html; charset=utf-8"
            "css" -> "text/css; charset=utf-8"
            "js" -> "text/javascript; charset=utf-8"
            "svg" -> "image/svg+xml"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "ico" -> "image/x-icon"
            "woff2" -> "font/woff2"
            else -> throw ApiException(404, "Arquivo inexistente.")
        }
        val bytes = if (webRoot != null) {
            val root = webRoot.toRealPath()
            val file = runCatching { root.resolve(path).normalize().toRealPath() }.getOrNull()
            if (file == null || !file.startsWith(root) || !Files.isRegularFile(file) || Files.size(file) > 16 * 1024 * 1024) {
                throw ApiException(404, "Arquivo inexistente.")
            }
            Files.readAllBytes(file)
        } else {
            javaClass.classLoader.getResourceAsStream("public/$path")?.use { it.readNBytes(16 * 1024 * 1024 + 1) }
                ?.takeIf { it.size <= 16 * 1024 * 1024 } ?: throw ApiException(404, "Arquivo inexistente.")
        }
        exchange.responseHeaders.set("Content-Type", type)
        exchange.responseHeaders.set("Cache-Control", "no-cache")
        if (exchange.requestMethod == "HEAD") {
            exchange.responseHeaders.set("Content-Length", bytes.size.toString())
            exchange.sendResponseHeaders(200, -1)
        } else {
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
    }
}
