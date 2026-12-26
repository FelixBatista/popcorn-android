// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.adapters

import android.content.Context
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.fragment.app.FragmentPagerAdapter
import butter.droid.R
import butter.droid.fragments.ShowDetailSeasonFragment

@Suppress("DEPRECATION")
class ShowDetailPagerAdapter(
    private val context: Context, manager: FragmentManager, private var pages: List<Fragment>
) : FragmentPagerAdapter(manager, BEHAVIOR_RESUME_ONLY_CURRENT_FRAGMENT) {
    override fun getItem(position: Int) = pages[position]
    override fun getCount() = pages.size
    fun setFragments(value: List<Fragment>) { pages = value; notifyDataSetChanged() }
    override fun getPageTitle(position: Int): CharSequence {
        val season = (pages[position] as? ShowDetailSeasonFragment)?.getSeasonNumber()
        return when (season) {
            null -> context.getString(R.string.about_series)
            0 -> context.getString(R.string.specials)
            else -> "${context.getString(R.string.season)} $season"
        }
    }
}
