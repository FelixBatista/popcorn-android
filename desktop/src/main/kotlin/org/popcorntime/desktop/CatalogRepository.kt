package org.popcorntime.desktop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
    private fun endpoint(base: String, path: String): URI {
        val uri = URI.create(base.trim().trimEnd('/') + "/" + path)
        require(uri.scheme == "https" && uri.host != null && uri.userInfo == null) { "Invalid HTTPS endpoint" }
        return uri
    }

    private suspend fun get(uri: URI): String = withContext(Dispatchers.IO) {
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
                bytes.toString(Charsets.UTF_8)
            }
        } finally {
            connection.disconnect()
        }
    }

    suspend fun catalog(type: TitleType, search: String?, page: Int = 1): List<CatalogTitle> =
        CatalogCodec.catalog(get(endpoint(catalogBase, CatalogPaths.catalog(type == TitleType.MOVIE, search, null, page))))

    suspend fun details(title: CatalogTitle): CatalogTitle =
        CatalogCodec.details(get(endpoint(catalogBase, "meta/" + title.type.apiName + "/" + CatalogPaths.encode(title.id) + ".json")))
            ?: error("Title details unavailable")

    suspend fun streams(type: TitleType, videoId: String): List<StreamSource> =
        CatalogCodec.streams(get(endpoint(streamsBase, "stream/" + type.apiName + "/" + CatalogPaths.encode(videoId) + ".json")))
}
