package org.popcorntime.android

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import butter.droid.R
import butter.droid.activities.SearchActivity
import butter.droid.fragments.MediaGenreSelectionFragment
import butter.droid.fragments.MediaListFragment
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CatalogFragmentTest {
    @Test fun opensSearchAndContinueWatchingGrids() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, SearchActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as SearchActivity
        try {
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                val manager = activity.supportFragmentManager
                manager.executePendingTransactions()
                assertNotNull(manager.findFragmentById(R.id.fragment) as? MediaListFragment)
                manager.beginTransaction().replace(R.id.fragment, MediaListFragment.newRecentInstance()).commitNow()
                val recent = manager.findFragmentById(R.id.fragment) as? MediaListFragment
                assertTrue(recent?.isAdded == true)
                manager.beginTransaction().replace(R.id.fragment, MediaGenreSelectionFragment.newInstance(null)).commitNow()
            }
        } finally { instrumentation.runOnMainSync { activity.finish() } }
    }
}
