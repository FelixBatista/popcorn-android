package org.popcorntime.android

import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import butter.droid.R
import butter.droid.activities.MediaDetailActivity
import butter.droid.base.providers.media.models.Episode
import butter.droid.base.providers.media.models.Show
import butter.droid.fragments.ShowDetailFragment
import butter.droid.fragments.ShowDetailSeasonFragment
import butter.droid.widget.WrappingViewPager
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ShowDetailTest {
    @Test fun restoresSeriesAndSeasonPagesAfterRecreation() {
        val show = Show().apply {
            title = "Synthetic series"; rating = "8.3"; imdbId = "synthetic"
            for (seasonNumber in 1..2) episodes.add(Episode().apply {
                season = seasonNumber; episode = 1; title = "Episode $seasonNumber"
            })
        }
        assertTrue(show.forEpisodeDialog().episodes.isEmpty())
        val intent = Intent(InstrumentationRegistry.getInstrumentation().targetContext, MediaDetailActivity::class.java).putExtra("media", show)
        ActivityScenario.launch<MediaDetailActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                activity.supportFragmentManager.executePendingTransactions()
                val fragment = activity.supportFragmentManager.findFragmentById(R.id.content)
                assertTrue(fragment is ShowDetailFragment)
                val pager = fragment!!.requireView().findViewById<WrappingViewPager>(R.id.pager)
                assertTrue(pager.adapter!!.count >= 2)
                pager.setCurrentItem(1, false)
            }
            scenario.recreate()
            scenario.onActivity { activity ->
                activity.supportFragmentManager.executePendingTransactions()
                val fragment = activity.supportFragmentManager.findFragmentById(R.id.content) as ShowDetailFragment
                assertEquals("Synthetic series", activity.getDetailShow()?.title)
                val pager = fragment.requireView().findViewById<WrappingViewPager>(R.id.pager)
                assertEquals(1, pager.currentItem)
                fragment.childFragmentManager.executePendingTransactions()
                assertTrue(fragment.childFragmentManager.fragments.any { it is ShowDetailSeasonFragment })
            }
        }
    }
}
