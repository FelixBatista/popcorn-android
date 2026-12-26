// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.android.tv

import android.view.KeyEvent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.content.preferences.PreferencesHandler
import butter.droid.base.utils.PrefUtils
import butter.droid.tv.activities.TVPreferencesActivity
import butter.droid.tv.fragments.TVPreferencesFragment
import butter.droid.tv.fragments.TVPreferencesListFragment
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TVPreferencesTest {
    private fun settings(activity: TVPreferencesActivity): TVPreferencesFragment {
        activity.fragmentManager.executePendingTransactions()
        return activity.fragmentManager.fragments.filterIsInstance<TVPreferencesFragment>().first()
    }

    private fun row(activity: TVPreferencesActivity, fragment: TVPreferencesFragment, key: String): Int =
        PreferencesHandler.ItemsGenerator.generate(activity, fragment, activity.updateManager, true)
            .indexOfFirst { it.prefKey == key }.also { assertTrue("Missing $key", it >= 0) }

    @Test fun toggleUpdatesItsActionAndDependentDescription() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val key = Prefs.SUBTITLE_SIZE_AUTO
        val existed = PrefUtils.contains(context, key)
        val previous = PrefUtils.get(context, key, false)
        try {
            ActivityScenario.launch(TVPreferencesActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val fragment = settings(activity)
                    val toggle = row(activity, fragment, key)
                    val size = row(activity, fragment, Prefs.SUBTITLE_SIZE)
                    val before = fragment.actions[size].description.toString()
                    fragment.onGuidedActionClicked(fragment.actions[toggle])
                    assertEquals(!previous, PrefUtils.get(context, key, false))
                    assertEquals(!previous, fragment.actions[toggle].isChecked)
                    assertNotEquals(before, fragment.actions[size].description.toString())
                }
            }
        } finally {
            if (existed) PrefUtils.save(context, key, previous) else PrefUtils.remove(context, key)
        }
    }

    @Test fun choiceSurvivesRecreation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val key = Prefs.DEFAULT_PROVIDER
        val existed = PrefUtils.contains(context, key)
        val previous = PrefUtils.get(context, key, 0)
        val selected = if (previous == 0) 1 else 0
        try {
            ActivityScenario.launch(TVPreferencesActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val fragment = settings(activity)
                    fragment.onGuidedActionClicked(fragment.actions[row(activity, fragment, key)])
                    activity.fragmentManager.executePendingTransactions()
                }
                scenario.recreate()
                scenario.onActivity { activity ->
                    activity.fragmentManager.executePendingTransactions()
                    val choices = activity.fragmentManager.fragments.filterIsInstance<TVPreferencesListFragment>().first()
                    choices.onGuidedActionClicked(choices.actions[selected])
                    assertEquals(selected, PrefUtils.get(context, key, 0))
                }
            }
        } finally {
            if (existed) PrefUtils.save(context, key, previous) else PrefUtils.remove(context, key)
        }
    }

    @Test fun speedUsesDialogWithoutAddingThousandsOfActions() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        ActivityScenario.launch(TVPreferencesActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val fragment = settings(activity)
                assertTrue(fragment.actions.size < 100)
                fragment.onGuidedActionClicked(fragment.actions[row(activity, fragment, Prefs.LIBTORRENT_DOWNLOAD_LIMIT)])
            }
            instrumentation.waitForIdleSync()
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        }
    }

    @Test fun remoteCenterTogglesFocusedSetting() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val key = Prefs.TRANSLATE_SYNOPSIS
        val existed = PrefUtils.contains(context, key)
        val previous = PrefUtils.get(context, key, true)
        try {
            ActivityScenario.launch(TVPreferencesActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val fragment = settings(activity)
                    fragment.setSelectedActionPosition(row(activity, fragment, key))
                }
                instrumentation.waitForIdleSync()
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
                instrumentation.waitForIdleSync()
                assertEquals(!previous, PrefUtils.get(context, key, true))
            }
        } finally {
            if (existed) PrefUtils.save(context, key, previous) else PrefUtils.remove(context, key)
        }
    }
}
