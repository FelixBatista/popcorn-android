// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.utils

import android.content.Context
import butter.droid.base.providers.media.models.Episode
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Show
import butter.droid.base.utils.LibraryStore
import org.popcorntime.shared.LibraryProfile

/** A stream must be allowed for both its series and its episode by the opening profile. */
object TVStreamAccess {
    fun catalog(context: Context, items: List<Media>, profile: LibraryProfile): List<Media> =
        items.filter { LibraryStore.allows(context, it, profile) }

    fun allowsEpisode(context: Context, show: Show, episode: Episode, profileId: String): Boolean {
        if (LibraryStore.activeProfileId(context) != profileId) return false
        val profile = LibraryStore.profile(context, profileId) ?: return false
        return allowsEpisode(context, show, episode, profile) &&
            LibraryStore.activeProfileId(context) == profileId
    }

    fun allowsEpisode(context: Context, show: Show, episode: Episode, profile: LibraryProfile): Boolean =
        LibraryStore.allows(context, show, profile) && LibraryStore.allows(context, episode, profile)
}
