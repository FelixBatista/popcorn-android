package org.popcorntime.android

import android.content.Intent
import androidx.recyclerview.widget.RecyclerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import butter.droid.R
import butter.droid.activities.PreferencesActivity
import butter.droid.base.content.preferences.*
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
}
