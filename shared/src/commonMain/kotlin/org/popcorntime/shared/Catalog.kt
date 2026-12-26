package org.popcorntime.shared

import kotlinx.serialization.json.*

enum class TitleType(val apiName: String) { MOVIE("movie"), SERIES("series") }

data class Episode(val id: String, val season: Int, val number: Int, val title: String)

data class CatalogTitle(
    val id: String,
    val type: TitleType,
    val title: String,
    val description: String = "",
    val poster: String = "",
    val year: String = "",
    val episodes: List<Episode> = emptyList(),
)

data class StreamSource(
    val location: String,
    val label: String,
    val fileIndex: Int? = null,
    val sizeBytes: Long? = null,
)

object CatalogCodec {
    private val json = Json { ignoreUnknownKeys = true }

    private fun JsonObject.text(name: String): String =
        (get(name) as? JsonPrimitive)?.contentOrNull.orEmpty()

    private fun title(node: JsonObject): CatalogTitle? {
        val id = node.text("imdb_id").ifEmpty { node.text("id") }
        if (id.isEmpty()) return null
        val type = if (node.text("type") == "movie") TitleType.MOVIE else TitleType.SERIES
        val episodes = (node["videos"] as? JsonArray).orEmpty().mapNotNull { item ->
            val video = item as? JsonObject ?: return@mapNotNull null
            val episodeId = video.text("id")
            if (episodeId.isEmpty()) return@mapNotNull null
            Episode(episodeId, video.text("season").toIntOrNull() ?: 0,
                (video.text("episode").ifEmpty { video.text("number") }).toIntOrNull() ?: 0, video.text("title").ifEmpty { video.text("name") })
        }.sortedWith(compareBy(Episode::season, Episode::number))
        return CatalogTitle(id, type, node.text("name").ifEmpty { node.text("title") }, node.text("description"),
            node.text("poster"), node.text("releaseInfo").ifEmpty { node.text("year") }, episodes)
    }

    fun catalog(response: String): List<CatalogTitle> =
        (json.parseToJsonElement(response).jsonObject["metas"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonObject)?.let(::title) }

    fun details(response: String): CatalogTitle? =
        (json.parseToJsonElement(response).jsonObject["meta"] as? JsonObject)?.let(::title)

    @JvmStatic
    fun magnet(hash: String, filename: String?, title: String?, sources: Array<String>): String {
        require(hash.matches(Regex("[a-fA-F0-9]{40}|[A-Z2-7a-z]{32}"))) { "Invalid torrent hash" }
        val name = filename?.takeIf { it.isNotBlank() } ?: title.orEmpty()
        return buildString {
            append("magnet:?xt=urn:btih:").append(hash)
            if (name.isNotEmpty()) append("&dn=").append(CatalogPaths.encode(name))
            sources.filter { it.startsWith("tracker:") }.forEach {
                append("&tr=").append(CatalogPaths.encode(it.removePrefix("tracker:")))
            }
        }
    }

    fun streams(response: String): List<StreamSource> =
        (json.parseToJsonElement(response).jsonObject["streams"] as? JsonArray).orEmpty().mapNotNull { item ->
            val node = item as? JsonObject ?: return@mapNotNull null
            val hash = node.text("infoHash")
            val title = node.text("title")
            val filename = (node["behaviorHints"] as? JsonObject)?.text("filename").orEmpty()
            val trackers = (node["sources"] as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toTypedArray()
            val location = node.text("url").takeIf { it.startsWith("magnet:") }
                ?: runCatching { magnet(hash, filename, title, trackers) }.getOrNull()
                ?: return@mapNotNull null
            StreamSource(location, title.ifEmpty { filename.ifEmpty { hash } },
                node.text("fileIdx").toIntOrNull()?.takeIf { it >= 0 })
        }
}
