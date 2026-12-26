package org.popcorntime.android

import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import androidx.appcompat.widget.SearchView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import butter.droid.R
import butter.droid.activities.SearchActivity
import butter.droid.base.providers.media.DiscoveryFiltersDialog
import butter.droid.fragments.SearchResultsFragment
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.popcorntime.shared.DiscoveryFilter
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class CatalogFragmentTest {
    @Test fun searchesAndAppliesCombinedFilters() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, SearchActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as SearchActivity
        val applied = AtomicReference<DiscoveryFilter?>()
        try {
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                val manager = activity.supportFragmentManager
                manager.executePendingTransactions()
                assertTrue(manager.findFragmentById(R.id.fragment) is SearchResultsFragment)
                val search = activity.findViewById<SearchView>(R.id.searchview)
                search.setQuery("Matrix", true)
                assertEquals("Matrix", search.query.toString())
                val dialog = DiscoveryFiltersDialog.show(activity, DiscoveryFilter()) { applied.set(it) }
                val fields = mutableListOf<EditText>()
                fun collect(view: View) {
                    if (view is EditText) fields.add(view)
                    if (view is ViewGroup) for (i in 0 until view.childCount) collect(view.getChildAt(i))
                }
                collect(checkNotNull(dialog.window).decorView)
                assertEquals(3, fields.size)
                fields[0].setText("Science Fiction")
                fields[1].setText("1999")
                fields[2].setText("R")
                dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
            }
            instrumentation.waitForIdleSync()
            assertEquals(DiscoveryFilter("Science Fiction", "1999", "R"), applied.get())
        } finally { instrumentation.runOnMainSync { activity.finish() } }
    }
}
