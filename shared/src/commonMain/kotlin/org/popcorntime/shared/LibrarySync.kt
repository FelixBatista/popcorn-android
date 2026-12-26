// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.shared

import kotlinx.serialization.json.*

/** Resolves concurrent updates consistently on both devices, including deletions. */
object LibrarySyncPolicy {
    fun accepts(current: LibraryRecord?, incoming: LibraryRecord): Boolean {
        if (current == null) return true
        if (current.key != incoming.key) return false
        if (current.updatedAt != incoming.updatedAt) return incoming.updatedAt > current.updatedAt
        if (current.deleted != incoming.deleted) return incoming.deleted
        return LibraryRecordCodec.encode(incoming).toString() > LibraryRecordCodec.encode(current).toString()
    }
}

/** Only portable library fields cross the local connection. */
object LibraryRecordCodec {
    private const val MAX_COLLECTIONS = 64

    fun encode(record: LibraryRecord): JsonObject = buildJsonObject {
        put("provider", record.key.provider)
        put("kind", record.key.kind.name)
        put("titleId", record.key.titleId)
        record.key.episodeId?.let { put("episodeId", it) }
        record.key.editionId?.let { put("editionId", it) }
        put("title", record.title)
        record.rating?.let { put("rating", it) }
        put("position", record.positionMs)
        record.durationMs?.let { put("duration", it) }
        put("completed", record.completed)
        put("continue", record.continueWatching)
        put("favorite", record.favorite)
        put("watchLater", record.watchLater)
        put("deleted", record.deleted)
        put("updated", record.updatedAt)
        put("watchedAt", record.watchedAt)
        put("collections", buildJsonArray { record.collections.sorted().forEach { add(it) } })
    }

    fun decode(value: JsonObject): LibraryRecord? {
        fun text(name: String): String? = (value[name] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            ?.takeIf { it.isNotBlank() && it.length <= 1024 }
        fun number(name: String): Long? = (value[name] as? JsonPrimitive)?.longOrNull
        fun flag(name: String): Boolean = (value[name] as? JsonPrimitive)?.booleanOrNull == true
        val provider = text("provider") ?: return null
        val titleId = text("titleId") ?: return null
        val kind = LibraryKind.entries.firstOrNull { it.name == text("kind") } ?: return null
        // An invalid optional identity must not be interpreted as an absent one.
        // Doing so could apply an edition's update to the canonical title.
        if ("episodeId" in value && text("episodeId") == null) return null
        if ("editionId" in value && text("editionId") == null) return null
        val episode = text("episodeId")
        if (kind == LibraryKind.EPISODE && episode == null) return null
        val updated = number("updated")?.takeIf { it > 0 } ?: return null
        val position = number("position")?.takeIf { it >= 0 } ?: return null
        val duration = number("duration")?.takeIf { it > 0 }
        if (duration != null && position > duration) return null
        val watchedAt = if ("watchedAt" in value) {
            number("watchedAt")?.takeIf { it >= 0 } ?: return null
        } else if (position > 0 || flag("completed")) updated else 0L
        val rating = number("rating")?.takeIf { it in 0..21 }?.toInt()
        val collectionValues = value["collections"] as? JsonArray
        if (value["collections"] != null && collectionValues == null) return null
        if (collectionValues != null && collectionValues.size > MAX_COLLECTIONS) return null
        val collections = mutableSetOf<String>()
        collectionValues?.forEach {
            val name = (it as? JsonPrimitive)?.takeIf { item -> item.isString }?.contentOrNull
                ?.takeIf { name -> name.isNotBlank() && name.length <= 80 }
                ?: return null
            collections.add(name)
        }
        return LibraryRecord(LibraryKey(provider, kind, titleId, episode, text("editionId")),
            text("title").orEmpty(), rating, position, duration, flag("completed"), flag("continue"),
            flag("favorite"), flag("watchLater"), flag("deleted"), updated, collections, watchedAt)
    }
}
