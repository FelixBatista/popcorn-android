package org.popcorntime.shared

import kotlinx.serialization.json.*

enum class TitleType(val apiName: String) { MOVIE("movie"), SERIES("series") }

data class EpisodeMarker(val type: String, val startMs: Long, val endMs: Long, val editionId: String)

data class Episode(val id: String, val season: Int, val number: Int, val title: String,
                   val markers: List<EpisodeMarker> = emptyList())

data class CatalogTitle(
    val id: String,
    val type: TitleType,
    val title: String,
    val description: String = "",
    val poster: String = "",
    val year: String = "",
    val episodes: List<Episode> = emptyList(),
    val genres: List<String> = emptyList(),
    val cast: List<String> = emptyList(),
    val directors: List<String> = emptyList(),
    val certification: String = "",
    val durationMs: Long? = null,
    val background: String = "",
    val runtime: String = "",
)

data class StreamSource(
    val location: String,
    val label: String,
    val fileIndex: Int? = null,
    val sizeBytes: Long? = null,
    val editionId: String? = null,
    val durationMs: Long? = null,
    val bitrateKbps: Long? = null,
    val seeds: Int? = null,
    val audioLanguages: Set<String> = emptySet(),
    val subtitleLanguages: Set<String> = emptySet(),
    val filename: String? = null,
)

object CatalogCodec {
    private val json = Json { ignoreUnknownKeys = true }

    private fun JsonObject.text(name: String): String =
        (get(name) as? JsonPrimitive)?.contentOrNull.orEmpty()

    private fun names(node: JsonObject, vararg fields: String): List<String> {
        for (field in fields) {
            val value = node[field] ?: continue
            val result = when (value) {
                is JsonArray -> value.mapNotNull { item ->
                    when (item) {
                        is JsonObject -> item.text("name").takeIf(String::isNotBlank)
                        is JsonPrimitive -> item.contentOrNull
                        else -> null
                    }
                }
                is JsonPrimitive -> value.contentOrNull.orEmpty().split(",").map(String::trim)
                else -> emptyList()
            }
            if (result.any(String::isNotBlank)) return result.filter(String::isNotBlank)
        }
        return emptyList()
    }

    private fun title(node: JsonObject): CatalogTitle? {
        val id = node.text("imdb_id").ifEmpty { node.text("id") }
        if (id.isEmpty()) return null
        val type = if (node.text("type") == "movie") TitleType.MOVIE else TitleType.SERIES
        val episodes = (node["videos"] as? JsonArray).orEmpty().mapNotNull { item ->
            val video = item as? JsonObject ?: return@mapNotNull null
            val episodeId = video.text("id")
            if (episodeId.isEmpty()) return@mapNotNull null
            val markers = (video["markers"] as? JsonArray).orEmpty().mapNotNull { raw ->
                val marker = raw as? JsonObject ?: return@mapNotNull null
                val type = marker.text("type").lowercase().takeIf { it == "intro" || it == "credits" } ?: return@mapNotNull null
                val start = marker.text("startMs").toLongOrNull()?.takeIf { it >= 0 } ?: return@mapNotNull null
                val end = marker.text("endMs").toLongOrNull()?.takeIf { it > start } ?: return@mapNotNull null
                val edition = marker.text("editionId").takeIf(String::isNotBlank) ?: return@mapNotNull null
                EpisodeMarker(type, start, end, edition)
            }
            Episode(episodeId, video.text("season").toIntOrNull() ?: 0,
                (video.text("episode").ifEmpty { video.text("number") }).toIntOrNull() ?: 0,
                video.text("title").ifEmpty { video.text("name") }, markers)
        }.sortedWith(compareBy(Episode::season, Episode::number))
        val minutes = Regex("""\d+""").find(node.text("runtime"))?.value?.toLongOrNull()?.takeIf { it in 1..1000 }
        return CatalogTitle(id, type, node.text("name").ifEmpty { node.text("title") }, node.text("description"),
            node.text("poster"), node.text("releaseInfo").ifEmpty { node.text("year") }, episodes,
            names(node, "genres", "genre"), names(node, "cast", "actors"), names(node, "director", "directors"),
            node.text("certification").ifEmpty { node.text("rated") }, minutes?.times(60_000),
            background = node.text("background").trim(),
            runtime = node.text("runtime").trim().let { value ->
                if (value.toDoubleOrNull()?.isFinite() == true) "$value min" else value
            })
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
            val hints = node["behaviorHints"] as? JsonObject
            val size = hints?.text("videoSize")?.toLongOrNull() ?: node.text("size").toLongOrNull()
            fun languages(name: String): Set<String> = (hints?.get(name) as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) }.toSet()
            StreamSource(location, title.ifEmpty { filename.ifEmpty { hash } },
                node.text("fileIdx").toIntOrNull()?.takeIf { it >= 0 }, size?.takeIf { it > 0 },
                hints?.text("editionId")?.takeIf(String::isNotBlank),
                hints?.text("durationMs")?.toLongOrNull()?.takeIf { it > 0 },
                hints?.text("bitrateKbps")?.toLongOrNull()?.takeIf { it > 0 },
                node.text("seeds").toIntOrNull()?.takeIf { it >= 0 }, languages("audioLanguages"), languages("subtitleLanguages"),
                filename = filename.filterNot { it.isISOControl() }.substringAfterLast('/').substringAfterLast('\\')
                    .take(1024).takeIf(String::isNotBlank))
        }
}
