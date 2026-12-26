package org.popcorntime.shared

enum class LibraryKind { MOVIE, SERIES, EPISODE, LOCAL }

/** Stable identity across sources. An edition identifies a specific cut when known. */
data class LibraryKey(
    val provider: String,
    val kind: LibraryKind,
    val titleId: String,
    val episodeId: String? = null,
    val editionId: String? = null,
) {
    val storageId: String
        get() = listOf(provider, kind.name, titleId, episodeId.orEmpty(), editionId.orEmpty())
            .joinToString("") { "${it.length}:$it" }
}

data class LibraryProfile(
    val id: String,
    val name: String,
    val child: Boolean = false,
    val maxRating: Int? = null,
)

data class LibraryProgress(
    val key: LibraryKey,
    val positionMs: Long = 0,
    val durationMs: Long? = null,
    val completed: Boolean = false,
    val continueWatching: Boolean = false,
    val updatedAt: Long = 0,
)

/** Portable library fields shared with desktop and paired devices. */
data class LibraryRecord(
    val key: LibraryKey,
    val title: String = "",
    val rating: Int? = null,
    val positionMs: Long = 0,
    val durationMs: Long? = null,
    val completed: Boolean = false,
    val continueWatching: Boolean = false,
    val favorite: Boolean = false,
    val watchLater: Boolean = false,
    val deleted: Boolean = false,
    val updatedAt: Long = 0,
    val collections: Set<String> = emptySet(),
    val watchedAt: Long = 0,
)

/** Ratings use the application's normalized age limit. Unknown ratings require guardian approval. */
object ProfilePolicy {
    fun allows(profile: LibraryProfile, rating: Int?): Boolean =
        !profile.child || (rating != null && profile.maxRating != null && rating <= profile.maxRating)
}
