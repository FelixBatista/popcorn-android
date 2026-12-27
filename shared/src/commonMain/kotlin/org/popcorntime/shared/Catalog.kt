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
    val originalLanguage: String? = null,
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

/** Normalize declared language tags without deriving a language from a country. */
object LanguageCodes {
    private val languages = (
        "aa ab ae af ak am an ar as av ay az ba be bg bh bi bm bn bo br bs ca ce ch co cr cs cu cv cy " +
        "da de dv dz ee el en eo es et eu fa ff fi fj fo fr fy ga gd gl gn gu gv ha he hi ho hr ht hu " +
        "hy hz ia id ie ig ii ik io is it iu ja jv ka kg ki kj kk kl km kn ko kr ks ku kv kw ky la " +
        "lb lg li ln lo lt lu lv mg mh mi mk ml mn mr ms mt my na nb nd ne ng nl nn no nr nv ny oc " +
        "oj om or os pa pi pl ps pt qu rm rn ro ru rw sa sc sd se sg si sk sl sm sn so sq sr ss st " +
        "su sv sw ta te tg th ti tk tl tn to tr ts tt tw ty ug uk ur uz ve vi vo wa wo xh yi yo za zh zu"
    ).split(' ').toSet()
    private val aliases = mapOf(
        "ara" to "ar", "ben" to "bn", "bul" to "bg", "cat" to "ca", "chi" to "zh", "zho" to "zh",
        "ces" to "cs", "cze" to "cs", "dan" to "da", "deu" to "de", "ger" to "de",
        "dut" to "nl", "nld" to "nl", "ell" to "el", "gre" to "el", "eng" to "en",
        "est" to "et", "fas" to "fa", "per" to "fa", "fin" to "fi", "fra" to "fr", "fre" to "fr",
        "heb" to "he", "hin" to "hi", "hrv" to "hr", "hun" to "hu", "ind" to "id", "isl" to "is",
        "ice" to "is", "ita" to "it", "jpn" to "ja", "kor" to "ko", "lat" to "la",
        "lav" to "lv", "lit" to "lt", "mac" to "mk", "mkd" to "mk", "may" to "ms", "msa" to "ms",
        "nor" to "no", "pol" to "pl", "por" to "pt", "rum" to "ro", "ron" to "ro",
        "rus" to "ru", "slk" to "sk", "slo" to "sk", "slv" to "sl", "spa" to "es",
        "sqi" to "sq", "alb" to "sq", "srp" to "sr", "swe" to "sv", "tam" to "ta", "tha" to "th",
        "tur" to "tr", "ukr" to "uk", "urd" to "ur", "vie" to "vi",
    )
    private val names = mapOf(
        "english" to "en", "inglês" to "en", "ingles" to "en",
        "portuguese" to "pt", "português" to "pt", "portugues" to "pt",
        "brazilian portuguese" to "pt-BR", "português brasileiro" to "pt-BR",
        "português do brasil" to "pt-BR", "português (brasil)" to "pt-BR",
        "portuguese (brazil)" to "pt-BR",
        "european portuguese" to "pt-PT", "português europeu" to "pt-PT",
        "português de portugal" to "pt-PT", "português (portugal)" to "pt-PT",
        "portuguese (portugal)" to "pt-PT",
        "french" to "fr", "francês" to "fr", "frances" to "fr", "français" to "fr",
        "spanish" to "es", "espanhol" to "es", "español" to "es",
        "italian" to "it", "italiano" to "it", "german" to "de", "alemão" to "de", "deutsch" to "de",
        "japanese" to "ja", "japonês" to "ja", "korean" to "ko", "coreano" to "ko",
        "chinese" to "zh", "chinês" to "zh", "mandarin" to "zh",
        "russian" to "ru", "russo" to "ru", "hindi" to "hi", "arabic" to "ar", "árabe" to "ar",
        "turkish" to "tr", "turco" to "tr", "polish" to "pl", "polonês" to "pl",
    )
    private val regions = (
        "AD AE AF AG AI AL AM AO AQ AR AS AT AU AW AX AZ BA BB BD BE BF BG BH BI BJ BL BM BN BO BQ BR BS BT BV BW BY BZ " +
        "CA CC CD CF CG CH CI CK CL CM CN CO CR CU CV CW CX CY CZ DE DJ DK DM DO DZ EC EE EG EH ER ES ET FI FJ FK " +
        "FM FO FR GA GB GD GE GF GG GH GI GL GM GN GP GQ GR GS GT GU GW GY HK HM HN HR HT HU ID IE IL IM IN IO IQ " +
        "IR IS IT JE JM JO JP KE KG KH KI KM KN KP KR KW KY KZ LA LB LC LI LK LR LS LT LU LV LY MA MC MD ME MF MG MH " +
        "MK ML MM MN MO MP MQ MR MS MT MU MV MW MX MY MZ NA NC NE NF NG NI NL NO NP NR NU NZ OM PA PE PF PG PH PK " +
        "PL PM PN PR PS PT PW PY QA RE RO RS RU RW SA SB SC SD SE SG SH SI SJ SK SL SM SN SO SR SS ST SV SX SY " +
        "SZ TC TD TF TG TH TJ TK TL TM TN TO TR TT TV TW TZ UA UG UM US UY UZ VA VC VE VG VI VN VU WF WS YE YT ZA ZM ZW"
    ).split(' ').toSet()
    private val scripts = setOf("latn", "cyrl", "hans", "hant", "arab", "deva", "jpan", "kore", "hebr", "grek", "thai")
    private val declaredTokens by lazy {
        val namePattern = names.keys.sortedByDescending(String::length).joinToString("|") { Regex.escape(it) }
        Regex("""(?<![\p{L}\d_])(?:$namePattern|[\p{L}]{2,3}(?:[-_][\p{L}\d]{2,8}){0,2})(?![\p{L}\d_])""",
            RegexOption.IGNORE_CASE)
    }

    fun normalize(raw: String?): String? {
        val text = raw?.trim()?.lowercase()?.replace('_', '-')?.takeIf { it.length in 2..40 } ?: return null
        names[text]?.let { return it.takeIf { code -> code.substringBefore('-') in languages } }
        val parts = text.split('-')
        if (parts.size !in 1..3) return null
        val language = aliases[parts[0]] ?: parts[0]
        if (language !in languages) return null
        val suffix = mutableListOf<String>()
        var index = 1
        if (index < parts.size && parts[index] in scripts) {
            val script = parts[index++]
            suffix += script.replaceFirstChar { it.uppercase() }
        }
        if (index < parts.size) {
            val region = parts[index++].uppercase()
            if (region !in regions && region != "419") return null
            suffix += region
        }
        if (index != parts.size) return null
        return (listOf(language) + suffix).joinToString("-")
    }

    fun match(language: String, preferred: String): Int {
        val first = normalize(language) ?: return 0
        val second = normalize(preferred) ?: return 0
        return when {
            first == second -> 2
            first.substringBefore('-') == second.substringBefore('-') -> 1
            else -> 0
        }
    }

    /** Read codes and names only from a segment already identified as an audio or subtitle field. */
    fun inDeclaredText(text: String): Set<String> {
        return declaredTokens.findAll(text).mapNotNull { match ->
            val token = match.value
            // An uppercase, standalone country abbreviation can have a different language
            // meaning (BR is Breton). Require a language tag such as pt-BR in this case.
            if (token.length == 2 && token == token.uppercase() && token in regions &&
                token.lowercase() !in setOf("fr", "it", "de", "es", "pt", "ru")) null
            else normalize(token)
        }.toCollection(linkedSetOf())
    }
}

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
            }, originalLanguage = LanguageCodes.normalize(node.text("originalLanguage"))
                ?: LanguageCodes.normalize(node.text("original_language")))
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

    /** Read only declared stream metadata. The caller supplies the playable location. */
    fun streamSource(node: JsonObject, location: String): StreamSource {
        val hints = node["behaviorHints"] as? JsonObject
        val filename = (hints?.text("filename").orEmpty().ifEmpty { node.text("filename") })
            .filterNot { it.isISOControl() }.substringAfterLast('/').substringAfterLast('\\')
            .take(1024).takeIf(String::isNotBlank)
        fun number(vararg keys: String): Long? {
            for (record in listOf(node, hints).filterNotNull()) {
                for (key in keys) {
                    val raw = (record[key] as? JsonPrimitive)?.contentOrNull?.trim() ?: continue
                    if (!raw.matches(Regex("[0-9]+"))) continue
                    val n = raw.toLongOrNull() ?: continue
                    if (n <= 9_007_199_254_740_991L) return n
                }
            }
            return null
        }
        fun languages(vararg keys: String): Set<String> {
            val result = linkedSetOf<String>()
            for (record in listOf(hints, node).filterNotNull()) {
                for (key in keys) {
                    val array = record[key] as? JsonArray ?: continue
                    for (item in array.take(32)) {
                        val raw = when (item) {
                            is JsonPrimitive -> item.takeIf { it.isString }?.contentOrNull
                            is JsonObject -> item.text("language").ifEmpty { item.text("lang") }.ifEmpty { item.text("code") }
                            else -> null
                        }
                        LanguageCodes.normalize(raw)?.let { if (result.size < 16) result.add(it) }
                    }
                }
            }
            return result
        }
        val title = node.text("title")
        return StreamSource(location, title.ifEmpty { filename.orEmpty().ifEmpty { node.text("infoHash") } },
            node.text("fileIdx").ifEmpty { node.text("fileIndex") }.toIntOrNull()?.takeIf { it >= 0 },
            number("sizeBytes", "videoSize", "size")?.takeIf { it > 0 },
            hints?.text("editionId")?.takeIf(String::isNotBlank),
            number("durationMs")?.takeIf { it > 0 }, number("bitrateKbps")?.takeIf { it > 0 },
            number("seeds")?.takeIf { it <= Int.MAX_VALUE }?.toInt(),
            languages("audioLanguages", "audio_languages"), languages("subtitleLanguages", "subtitle_languages"), filename)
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
            streamSource(node, location)
        }
}
