// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.adapters

import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.fragment.app.FragmentStatePagerAdapter
import butter.droid.R
import butter.droid.base.providers.media.MediaProvider
import butter.droid.base.utils.LocaleUtils
import butter.droid.fragments.MediaGenreSelectionFragment
import butter.droid.fragments.MediaListFragment
import java.util.Locale

/** Creates catalog tabs and propagates genre changes to restored child fragments. */
@Suppress("DEPRECATION")
class MediaPagerAdapter(
    private val provider: MediaProvider,
    private val fragments: FragmentManager,
    private val tabs: List<MediaProvider.NavInfo>,
    initialGenre: String? = null,
) : FragmentStatePagerAdapter(fragments, BEHAVIOR_RESUME_ONLY_CURRENT_FRAGMENT) {
    private val hasGenres = provider.getGenres().isNotEmpty()
    private var genre = initialGenre

    override fun getCount() = 1 + (if (hasGenres) 1 else 0) + tabs.size

    override fun getPageTitle(position: Int): CharSequence {
        val label = when {
            position == 0 -> providerLabel(R.string.continue_watching)
            hasGenres && position == 1 -> providerLabel(R.string.genres)
            else -> tabs[position - 1 - if (hasGenres) 1 else 0].label
        }
        return label.uppercase(LocaleUtils.getCurrent() ?: Locale.getDefault())
    }

    private fun providerLabel(id: Int) = butter.droid.base.ButterApplication.getAppContext().getString(id)

    override fun getItem(position: Int): Fragment = when {
        position == 0 -> MediaListFragment.newRecentInstance()
        hasGenres && position == 1 -> MediaGenreSelectionFragment.newInstance(null)
        else -> tabs[position - 1 - if (hasGenres) 1 else 0].let {
            MediaListFragment.newInstance(MediaListFragment.Mode.NORMAL, it.filter, it.order, genre)
        }
    }

    fun selectGenre(value: String) {
        genre = value
        provider.cancel()
        fragments.fragments.filterIsInstance<MediaListFragment>().forEach { it.changeGenre(value) }
    }
}
