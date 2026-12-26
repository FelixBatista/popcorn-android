package org.popcorntime.android

import android.content.Intent
import android.app.AlertDialog
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import butter.droid.R
import butter.droid.activities.PreferencesActivity
import butter.droid.base.content.preferences.*
import butter.droid.base.providers.subs.SubsProvider
import butter.droid.base.utils.PrefUtils
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PreferencesTest {
    private class Handler : PreferencesHandler {
        var mode: PreferencesHandler.SelectionMode? = null
        var current: Any? = null
        var selection: PreferencesHandler.OnSelectionListener? = null
        override fun openListSelection(title: String, items: Array<String>?, mode: PreferencesHandler.SelectionMode,
            currentValue: Any?, lowLimit: Int, highLimit: Int, onClickListener: PreferencesHandler.OnSelectionListener) {
            this.mode = mode; current = currentValue; selection = onClickListener
        }
        override fun showMessage(message: String) = Unit
    }
    private fun find(items: List<PrefItem>, key: String) = items.firstOrNull { it.prefKey == key }

    @Test fun generatesPhoneAndTvSettings() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val handler = Handler()
        val phone = PreferencesHandler.ItemsGenerator.generate(context, handler, null, false)
        val tv = PreferencesHandler.ItemsGenerator.generate(context, handler, null, true)
        assertNotNull(find(phone, Prefs.WIFI_ONLY))
        assertNull(find(tv, Prefs.WIFI_ONLY))
        for (key in listOf(Prefs.DEFAULT_PROVIDER, Prefs.CONTENT_LOCALE, Prefs.SUBTITLE_SIZE,
            Prefs.LIBTORRENT_DOWNLOAD_LIMIT, Prefs.STORAGE_LOCATION, Prefs.HW_ACCELERATION)) {
            assertNotNull(key, find(phone, key))
            assertNotNull(key, find(tv, key))
        }
    }

    @Test fun opensPhoneSettings() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, PreferencesActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as PreferencesActivity
        try {
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                val list = activity.findViewById<RecyclerView>(R.id.recyclerView)
                assertNotNull(list.adapter)
                assertTrue(list.adapter!!.itemCount > 0)
            }
        } finally { instrumentation.runOnMainSync { activity.finish() } }
    }

    @Test fun changesRefreshOnlyDependentRowsWithoutReplacingAdapter() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val key = Prefs.SUBTITLE_SIZE_AUTO
        val existed = PrefUtils.contains(context, key)
        val previous = PrefUtils.get(context, key, false)
        val activity = instrumentation.startActivitySync(Intent(context, PreferencesActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as PreferencesActivity
        try {
            instrumentation.runOnMainSync {
                val list = activity.findViewById<RecyclerView>(R.id.recyclerView)
                val adapter = checkNotNull(list.adapter)
                val changes = mutableListOf<Int>()
                var fullRefresh = false
                val observer = object : RecyclerView.AdapterDataObserver() {
                    override fun onChanged() { fullRefresh = true }
                    override fun onItemRangeChanged(positionStart: Int, itemCount: Int) {
                        for (position in positionStart until positionStart + itemCount) changes += position
                    }
                }
                adapter.registerAdapterDataObserver(observer)
                try {
                    PrefUtils.save(context, key, !previous)
                    assertSame(adapter, list.adapter)
                    assertFalse(fullRefresh)
                    assertEquals(2, changes.distinct().size)
                } finally { adapter.unregisterAdapterDataObserver(observer) }
            }
        } finally {
            instrumentation.runOnMainSync {
                if (existed) PrefUtils.save(context, key, previous) else PrefUtils.remove(context, key)
                activity.finish()
            }
        }
    }

    @Test fun selectionStillAppliesAfterActivityRecreation() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val key = Prefs.DEFAULT_PROVIDER
        val existed = PrefUtils.contains(context, key)
        val previous = PrefUtils.get(context, key, 0)
        val selected = if (previous == 0) 1 else 0
        try {
            ActivityScenario.launch(PreferencesActivity::class.java).use { scenario ->
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    val list = activity.findViewById<RecyclerView>(R.id.recyclerView)
                    assertTrue(checkNotNull(list.findViewHolderForAdapterPosition(1)).itemView.performClick())
                }
                instrumentation.waitForIdleSync()
                scenario.recreate()
                scenario.onActivity { activity ->
                    activity.supportFragmentManager.executePendingTransactions()
                    val fragment = activity.supportFragmentManager.findFragmentByTag("overlay_fragment")
                    val dialog = (fragment as? androidx.fragment.app.DialogFragment)?.dialog as? AlertDialog
                    val choices = checkNotNull(dialog).listView
                    assertTrue(choices.performItemClick(null, selected, selected.toLong()))
                    assertEquals(selected, PrefUtils.get(context, key, 0))
                }
            }
        } finally {
            if (existed) PrefUtils.save(context, key, previous) else PrefUtils.remove(context, key)
        }
    }

    @Test fun speedSelectionStoresBytesPerSecond() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val handler = Handler()
        val key = Prefs.LIBTORRENT_DOWNLOAD_LIMIT
        val existed = PrefUtils.contains(context, key)
        val previous = PrefUtils.get(context, key, 0)
        try {
            for (tv in listOf(false, true)) {
                PrefUtils.save(context, key, 45000)
                val item = find(PreferencesHandler.ItemsGenerator.generate(context, handler, null, tv), key)!!
                item.onClick()
                assertEquals(PreferencesHandler.SelectionMode.NUMBER_SEEK, handler.mode)
                assertEquals(if (tv) 45 else 45000, handler.current)
                handler.selection!!.onSelection(0, 123)
                assertEquals(123000, PrefUtils.get(context, key, 0))
            }
        } finally {
            if (existed) PrefUtils.save(context, key, previous) else PrefUtils.remove(context, key)
        }
    }

    @Test fun togglesPersistTheirDisplayedValues() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val items = PreferencesHandler.ItemsGenerator.generate(context, Handler(), null, false)
        val keys = listOf(Prefs.WIFI_ONLY, Prefs.TRANSLATE_SYNOPSIS, Prefs.TRANSLATE_POSTER,
            Prefs.TRANSLATE_EPISODES, Prefs.CONTENT_LOCALE_ONLY, Prefs.SUBTITLE_SIZE_AUTO,
            Prefs.REMOVE_CACHE, Prefs.SHOW_VPN, Prefs.AUTOMATIC_UPDATES)
        for (key in keys) {
            val item = checkNotNull(find(items, key))
            val existed = PrefUtils.contains(context, key)
            val previous = item.value as Boolean
            try {
                item.onClick()
                assertEquals(key, !previous, item.value as Boolean)
                assertTrue(key, item.subtitle.isNotEmpty())
            } finally {
                if (existed) PrefUtils.save(context, key, previous) else PrefUtils.remove(context, key)
            }
        }
    }

    @Test fun selectionsSaveExpectedValues() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val handler = Handler()
        val items = PreferencesHandler.ItemsGenerator.generate(context, handler, null, false)
        val selections = listOf(
            Triple(Prefs.DEFAULT_PROVIDER, 1, 1),
            Triple(Prefs.QUALITY_DEFAULT, 0, "1080p"),
            Triple(Prefs.TRANSLATE_TITLE, 2, "translated"),
            Triple(Prefs.SUBTITLE_DEFAULT, 0, SubsProvider.SUBTITLE_LANGUAGE_NONE),
            Triple(Prefs.HW_ACCELERATION, 2, 1),
            Triple(Prefs.PIXEL_FORMAT, 2, "YV12"),
        )
        for ((key, position, expected) in selections) {
            val item = checkNotNull(find(items, key))
            val existed = PrefUtils.contains(context, key)
            val previous = item.value
            try {
                item.onClick()
                checkNotNull(handler.selection).onSelection(position, null)
                assertEquals(key, expected, item.value)
            } finally {
                if (!existed) PrefUtils.remove(context, key)
                else when (previous) {
                    is Int -> PrefUtils.save(context, key, previous)
                    is String -> PrefUtils.save(context, key, previous)
                }
            }
        }
    }
}
