package org.popcorntime.desktop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap
import org.popcorntime.shared.CatalogCodec
import org.popcorntime.shared.CatalogPaths
import org.popcorntime.shared.CatalogTitle
import org.popcorntime.shared.StreamSource
import org.popcorntime.shared.TitleType
import java.net.HttpURLConnection
import java.net.URI

/** Network access stays off the UI thread and responses have a fixed size limit. */
class CatalogRepository(
    private val catalogBase: String,
    private val streamsBase: String,
) {
    private val cache = ConcurrentHashMap<URI, Pair<Long, String>>()
    private val requests = Semaphore(4)

    private fun endpoint(base: String, path: String): URI {
        val uri = URI.create(base.trim().trimEnd('/') + "/" + path)
        require(uri.scheme == "https" && uri.host != null && uri.userInfo == null) { "Invalid HTTPS endpoint" }
        return uri
    }

    private suspend fun get(uri: URI): String = withContext(Dispatchers.IO) {
        cache[uri]?.takeIf { System.currentTimeMillis() - it.first < 300_000 }?.let { return@withContext it.second }
        val connection = uri.toURL().openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 25_000
        connection.setRequestProperty("Accept", "application/json")
        try {
            check(connection.responseCode in 200..299) { "HTTP " + connection.responseCode }
            connection.inputStream.use { input ->
                val limit = 8 * 1024 * 1024
                val bytes = input.readNBytes(limit + 1)
                require(bytes.size <= limit) { "Response exceeds size limit" }
                bytes.toString(Charsets.UTF_8).also { body ->
                    if (cache.size > 256) cache.clear()
                    cache[uri] = System.currentTimeMillis() to body
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    suspend fun catalog(type: TitleType, search: String?, page: Int = 1): List<CatalogTitle> {
        val response = get(endpoint(catalogBase, CatalogPaths.catalog(type == TitleType.MOVIE, search, null, page)))
        return withContext(Dispatchers.Default) {
            DesktopArtwork.remember(response)
            CatalogCodec.catalog(response)
        }
    }

    /** Search the provider and a bounded local catalog, including available credits. */
    suspend fun discovery(type: TitleType, search: String, page: Int, enrich: Boolean): List<CatalogTitle> = coroutineScope {
        suspend fun <T> partial(block: suspend () -> T): T? = try { block() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { null }
        val direct = async { partial { catalog(type, search, page) } }
        if (!enrich || search.isBlank()) return@coroutineScope direct.await()
            ?: error("Catálogo indisponível.")
        val browse = async { partial { catalog(type, "", 1) } }
        val found = (direct.await().orEmpty() + browse.await().orEmpty()).distinctBy { it.id }
        val enriched = found.take(25).map { title ->
            async { requests.withPermit { partial { details(title) } ?: title } }
        }.map { it.await() }
        (enriched + found.drop(25)).distinctBy { it.id }
    }

    suspend fun details(title: CatalogTitle): CatalogTitle {
        val response = get(endpoint(catalogBase, "meta/" + title.type.apiName + "/" + CatalogPaths.encode(title.id) + ".json"))
        return withContext(Dispatchers.Default) {
            DesktopArtwork.remember(response)
            CatalogCodec.details(response) ?: error("Title details unavailable")
        }
    }

    suspend fun streams(type: TitleType, videoId: String): List<StreamSource> =
        CatalogCodec.streams(get(endpoint(streamsBase, "stream/" + type.apiName + "/" + CatalogPaths.encode(videoId) + ".json")))
}
