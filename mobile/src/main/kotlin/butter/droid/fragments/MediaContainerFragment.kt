// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.fragments

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.viewpager.widget.ViewPager
import butter.droid.MobileButterApplication
import butter.droid.R
import butter.droid.activities.MainActivity
import butter.droid.adapters.MediaPagerAdapter
import butter.droid.base.manager.provider.ProviderManager
import butter.droid.base.utils.PlaybackResumeStore
import javax.inject.Inject

/** Hosts the catalog tabs and restores the selected genre with the pager. */
class MediaContainerFragment : Fragment() {
    @Inject lateinit var providers: ProviderManager
    private var pager: ViewPager? = null
    private var genre: String? = null
    var currentSelection: Int = 0
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MobileButterApplication.getAppContext().component.inject(this)
        genre = savedInstanceState?.getString(STATE_GENRE)
        childFragmentManager.setFragmentResultListener(MediaGenreSelectionFragment.RESULT_KEY, this) { _, result ->
            result.getString(MediaGenreSelectionFragment.GENRE_KEY)?.let {
                genre = it
                (pager?.adapter as? MediaPagerAdapter)?.selectGenre(it)
            }
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        inflater.inflate(R.layout.fragment_media_container, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val current = view.findViewById<ViewPager>(R.id.pager)
        pager = current
        val provider = providers.currentMediaProvider
        val adapter = MediaPagerAdapter(provider, childFragmentManager, provider.getNavigation(), genre)
        current.adapter = adapter
        current.addOnPageChangeListener(object : ViewPager.SimpleOnPageChangeListener() {
            override fun onPageSelected(position: Int) { currentSelection = position }
        })
        if (savedInstanceState == null) {
            val type = providers.currentMediaProviderType
            val hasRecent = PlaybackResumeStore.getRecentEntries(requireContext()).any {
                it.info.getMedia()?.getProviderType() == type
            }
            if (!hasRecent && adapter.count > 2) current.setCurrentItem(2, false)
        }
        currentSelection = current.currentItem
    }

    @Suppress("DEPRECATION")
    override fun onActivityCreated(savedInstanceState: Bundle?) {
        super.onActivityCreated(savedInstanceState)
        (activity as? MainActivity)?.updateTabs(this, currentSelection)
    }

    fun getViewPager(): ViewPager? = pager

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_GENRE, genre)
    }

    override fun onDestroyView() {
        pager?.clearOnPageChangeListeners()
        pager = null
        super.onDestroyView()
    }

    companion object {
        private const val STATE_GENRE = "selected_genre"
        @JvmStatic fun newInstance() = MediaContainerFragment()
    }
}
