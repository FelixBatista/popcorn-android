// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.desktop

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.net.URI

/** Optional artwork supplied by the catalog. Older library records still work with their posters. */
internal object DesktopArtwork {
    private val backgrounds = object : LinkedHashMap<String, String>(100, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 600
    }

    private fun httpsUrl(value: String): String? = runCatching { URI(value) }.getOrNull()
        ?.takeIf { it.scheme.equals("https", ignoreCase = true) && it.host != null && it.userInfo == null }
        ?.toString()

    fun remember(response: String) {
        val root = runCatching { Json.parseToJsonElement(response) as? JsonObject }.getOrNull() ?: return
        val nodes = (root["metas"] as? JsonArray)?.mapNotNull { it as? JsonObject }
            ?: listOfNotNull(root["meta"] as? JsonObject)
        fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
        synchronized(backgrounds) {
            nodes.forEach { node ->
                val id = node.string("imdb_id").ifBlank { node.string("id") }
                val image = listOf("background", "backdrop", "fanart")
                    .firstNotNullOfOrNull { key -> httpsUrl(node.string(key)) }
                if (id.isNotBlank() && image != null) backgrounds[id] = image
            }
        }
    }

    fun background(id: String): String? = synchronized(backgrounds) { backgrounds[id] }
}
