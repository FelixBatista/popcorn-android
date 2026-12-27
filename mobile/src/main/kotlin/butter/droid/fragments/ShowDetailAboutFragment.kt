// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.fragments

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.RatingBar
import android.widget.TextView
import butter.droid.R
import butter.droid.base.providers.media.models.Show
import butter.droid.base.utils.VersionUtils
import butter.droid.fragments.base.BaseDetailFragment
import butter.droid.fragments.dialog.SynopsisDialogFragment

class ShowDetailAboutFragment : BaseDetailFragment() {
    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val root = inflater.inflate(R.layout.fragment_detail_about, container, false)
        if (VersionUtils.isJellyBean() && container != null) root.minimumHeight = container.minimumHeight
        val show = (parentFragment as? ShowDetailFragment)?.show ?: return root
        root.findViewById<TextView>(R.id.title).text = show.title
        val rating = root.findViewById<RatingBar>(R.id.rating)
        val score = show.rating?.toDoubleOrNull()?.takeIf { it >= 0 }?.toInt()
        rating.visibility = if (score == null) View.GONE else View.VISIBLE
        if (score != null) {
            rating.progress = score.coerceIn(0, rating.max)
            rating.contentDescription = "Rating: ${rating.progress} out of ${rating.max}"
        }
        root.findViewById<TextView>(R.id.meta).text = buildList {
            show.year?.takeIf { it.isNotBlank() }?.let(::add)
            when (show.status) {
                Show.Status.CONTINUING -> add(getString(R.string.continuing))
                Show.Status.ENDED, Show.Status.CANCELED -> add(getString(R.string.ended))
                else -> Unit
            }
            show.genre?.takeIf { it.isNotBlank() }?.let(::add)
        }.joinToString(" • ")
        val synopsis = root.findViewById<TextView>(R.id.synopsis)
        val buttons = root.findViewById<View>(R.id.info_buttons)
        synopsis.text = show.synopsis
        buttons.visibility = View.VISIBLE
        val more = root.findViewById<View>(R.id.read_more)
        more.visibility = View.GONE
        root.findViewById<View>(R.id.similar_titles).setOnClickListener {
            butter.droid.activities.SearchActivity.startSimilar(requireContext(), show)
        }
        if (!show.synopsis.isNullOrEmpty()) synopsis.post {
            val layout = synopsis.layout
            if (layout != null && layout.lineCount > 0 && layout.getEllipsisCount(layout.lineCount - 1) > 0) {
                more.visibility = View.VISIBLE
            }
        }
        root.findViewById<View>(R.id.magnet).visibility = View.GONE
        val watch = root.findViewById<android.widget.Button>(R.id.play_button)
        val firstEpisode = show.episodes.filter { it.season > 0 && it.episode > 0 }
            .minWithOrNull(compareBy({ it.season }, { it.episode })) ?: show.episodes.firstOrNull()
        watch.visibility = if (firstEpisode == null) View.GONE else View.VISIBLE
        watch.setOnClickListener {
            if (firstEpisode != null && !parentFragmentManager.isStateSaved &&
                parentFragmentManager.findFragmentByTag("episode_dialog") == null) {
                butter.droid.fragments.dialog.EpisodeDialogFragment.newInstance(show, firstEpisode, autoPlay = true)
                    .show(parentFragmentManager, "episode_dialog")
            }
        }
        root.findViewById<View>(R.id.read_more).setOnClickListener {
            if (parentFragmentManager.findFragmentByTag("overlay_fragment") == null) {
                SynopsisDialogFragment().apply {
                    arguments = Bundle().apply { putString("text", show.synopsis) }
                }.show(parentFragmentManager, "overlay_fragment")
            }
        }
        return root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        (parentFragment as? ShowDetailFragment)?.show?.let {
            butter.droid.ui.StreamingLibraryButton.bind(this, view, it)
        }
    }

    companion object {
        @JvmStatic fun newInstance() = ShowDetailAboutFragment()
    }
}
