package org.popcorntime.shared

/** Builds Cinemeta catalog paths for every platform. */
object CatalogPaths {
    @JvmStatic
    fun catalog(movies: Boolean, keywords: String?, genre: String?, page: Int?): String {
        val type = if (movies) "movie" else "series"
        val extras = mutableListOf<String>()
        val search = SearchQuery.normalize(keywords.orEmpty())
        val category = genre?.trim().orEmpty()
        if (search.isNotEmpty()) {
            extras += "search=${encode(search)}"
        } else if (category.isNotEmpty() && !category.equals("all", ignoreCase = true)) {
            extras += "genre=${encode(normalizeGenre(category))}"
        }
        if (page != null && page > 1) extras += "skip=${(page.toLong() - 1) * 50}"
        val suffix = if (extras.isEmpty()) "" else "/" + extras.joinToString("&")
        return "catalog/$type/top$suffix.json"
    }

    private fun normalizeGenre(genre: String): String {
        if (genre in setOf("Sci-Fi", "Game-Show", "Reality-TV", "Talk-Show")) return genre
        return when (val normalized = genre.lowercase()) {
            "science-fiction", "sci-fi" -> "Sci-Fi"
            "sports" -> "Sport"
            else -> normalized.replaceFirstChar { it.uppercase() }
        }
    }

    @JvmStatic
    fun encode(value: String): String = buildString {
        val hex = "0123456789ABCDEF"
        for (byte in value.encodeToByteArray()) {
            val n = byte.toInt() and 255
            if (n in 65..90 || n in 97..122 || n in 48..57 || n == 45 || n == 95 || n == 46 || n == 42) {
                append(n.toChar())
            } else {
                append('%')
                append(hex[n ushr 4])
                append(hex[n and 15])
            }
        }
    }
}
