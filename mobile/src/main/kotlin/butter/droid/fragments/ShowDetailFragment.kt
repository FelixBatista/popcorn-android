// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.fragments

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.RatingBar
import android.widget.TextView
import androidx.fragment.app.Fragment
import butter.droid.R
import butter.droid.activities.MediaDetailActivity
import butter.droid.adapters.ShowDetailPagerAdapter
import butter.droid.base.providers.media.models.Show
import butter.droid.base.utils.PixelUtils
import butter.droid.base.utils.VersionUtils
import butter.droid.fragments.base.BaseDetailFragment
import butter.droid.fragments.dialog.SynopsisDialogFragment
import butter.droid.widget.ObservableParallaxScrollView
import butter.droid.widget.WrappingViewPager
import com.google.android.material.tabs.TabLayout
import com.squareup.picasso.Picasso

/** Show details own the season pages. The activity retains the catalog in its intent. */
class ShowDetailFragment : BaseDetailFragment() {
    internal val show: Show? get() = (activity as? MediaDetailActivity)?.getDetailShow()
    private var tabs: TabLayout? = null
    private var shadow: View? = null
    private var tablet = false
    private val scrollListener = ObservableParallaxScrollView.Listener { y, _ ->
        val tab = tabs
        val top = shadow
        val current = show
        if (!tablet && y > 0 && tab != null && top != null && current != null) {
            val header = detailActivity.getHeaderHeight()
            if (y < header && header > 0) {
                top.alpha = 1f - y.toFloat() / header
                tab.setBackgroundColor(android.graphics.Color.TRANSPARENT)
                tab.translationY = 0f
            } else {
                top.alpha = 0f
                tab.setBackgroundColor(androidx.core.content.ContextCompat.getColor(requireContext(), R.color.cinema_surface))
                tab.translationY = (y - header).toFloat()
            }
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val root = inflater.inflate(R.layout.fragment_showdetail, container, false)
        val pager = root.findViewById<WrappingViewPager>(R.id.pager)
        val tab = root.findViewById<TabLayout>(R.id.tabs)
        tabs = tab
        shadow = root.findViewById(R.id.top)
        if (VersionUtils.isJellyBean() && container != null) {
            val height = container.minimumHeight + PixelUtils.getPixelsFromDp(detailActivity, 48)
            root.minimumHeight = height
            pager.minimumHeight = height
        }
        val current = show ?: return root
        tab.tabMode = TabLayout.MODE_SCROLLABLE
        tab.tabGravity = TabLayout.GRAVITY_CENTER
        val cover = root.findViewById<ImageView?>(R.id.cover_image)
        tablet = cover != null
        val pages = ArrayList<Fragment>()
        if (cover != null) {
            root.findViewById<View>(R.id.similar_titles).setOnClickListener {
                butter.droid.activities.SearchActivity.startSimilar(requireContext(), current)
            }
            root.findViewById<TextView>(R.id.title).text = current.title
            val rating = root.findViewById<RatingBar>(R.id.rating)
            rating.progress = current.rating?.toDoubleOrNull()?.toInt()?.coerceIn(0, rating.max) ?: 0
            root.findViewById<TextView>(R.id.aired).text = metadata(current)
            val synopsis = root.findViewById<TextView>(R.id.synopsis)
            val more = root.findViewById<TextView>(R.id.read_more)
            synopsis.text = current.synopsis
            more.visibility = View.GONE
            if (!current.synopsis.isNullOrEmpty()) {
                synopsis.post {
                    val layout = synopsis.layout
                    if (layout != null && layout.lineCount > 0 && layout.getEllipsisCount(layout.lineCount - 1) > 0) {
                        more.visibility = View.VISIBLE
                    }
                }
            }
            more.setOnClickListener { showSynopsis(current.synopsis) }
            Picasso.get().load(current.image).fit().centerCrop().into(cover)
            tab.setSelectedTabIndicatorColor(androidx.core.content.ContextCompat.getColor(requireContext(), R.color.cinema_accent))
        } else {
            root.findViewById<View>(R.id.background)?.let { background ->
                background.post {
                    val params = background.layoutParams
                    if (params.height > 0) {
                        params.height = (params.height - tab.height).coerceAtLeast(0)
                        background.layoutParams = params
                    }
                }
            }
            pages.add(ShowDetailAboutFragment.newInstance())
        }
        val seasons = current.episodes.map { it.season }.distinct().sorted()
        (seasons.filter { it != 0 } + seasons.filter { it == 0 }).forEach { season ->
            pages.add(ShowDetailSeasonFragment.newInstance(season, androidx.core.content.ContextCompat.getColor(requireContext(), R.color.cinema_surface)))
        }
        val adapter = ShowDetailPagerAdapter(detailActivity, childFragmentManager, pages)
        pager.adapter = adapter
        tab.setupWithViewPager(pager)
        if (adapter.count == 1) tab.tabMode = TabLayout.MODE_FIXED
        detailActivity.setSubScrollListener(scrollListener)
        return root
    }

    private fun metadata(show: Show): String = buildList {
        show.year?.takeIf { it.isNotBlank() }?.let(::add)
        when (show.status) {
            Show.Status.CONTINUING -> add(getString(R.string.continuing))
            Show.Status.ENDED, Show.Status.CANCELED -> add(getString(R.string.ended))
            else -> Unit
        }
        show.genre?.takeIf { it.isNotBlank() }?.let(::add)
    }.joinToString(" • ")

    private fun showSynopsis(text: String?) {
        if (parentFragmentManager.findFragmentByTag("overlay_fragment") != null) return
        SynopsisDialogFragment().apply { arguments = Bundle().apply { putString("text", text) } }
            .show(parentFragmentManager, "overlay_fragment")
    }

    override fun onDestroyView() {
        (activity as? MediaDetailActivity)?.setSubScrollListener(null)
        tabs = null
        shadow = null
        super.onDestroyView()
    }

    companion object {
        @JvmStatic fun newInstance() = ShowDetailFragment()
    }
}
