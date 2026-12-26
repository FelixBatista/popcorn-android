// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.fragments

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import butter.droid.R
import butter.droid.adapters.EpisodeListAdapter
import butter.droid.base.utils.VersionUtils
import butter.droid.fragments.base.BaseDetailFragment
import butter.droid.fragments.dialog.EpisodeDialogFragment
import butter.droid.widget.LinearList

class ShowDetailSeasonFragment : BaseDetailFragment() {
    fun getSeasonNumber(): Int = arguments?.getInt(SEASON) ?: 0

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val list = inflater.inflate(R.layout.fragment_showdetail_season, container, false) as LinearList
        if (VersionUtils.isJellyBean() && container != null) list.minimumHeight = container.minimumHeight
        val show = (parentFragment as? ShowDetailFragment)?.show
        val episodes = show?.episodes.orEmpty().filter { it.season == getSeasonNumber() }.sortedBy { it.episode }
        val color = arguments?.getInt(COLOR, 0) ?: 0
        list.setOnItemClickListener { view ->
            val episode = episodes.getOrNull(list.indexOfChild(view))
            if (show != null && episode != null && parentFragmentManager.findFragmentByTag("episode_dialog") == null) {
                EpisodeDialogFragment.newInstance(show.forEpisodeDialog(), episode)
                    .show(parentFragmentManager, "episode_dialog")
            }
        }
        list.setAdapter(EpisodeListAdapter(inflater, episodes, color))
        return list
    }

    companion object {
        private const val SEASON = "season"
        private const val COLOR = "color"
        @JvmStatic fun newInstance(season: Int, color: Int) = ShowDetailSeasonFragment().apply {
            arguments = Bundle().apply { putInt(SEASON, season); putInt(COLOR, color) }
        }
    }
}
