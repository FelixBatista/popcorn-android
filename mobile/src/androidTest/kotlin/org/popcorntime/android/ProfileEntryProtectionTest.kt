// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.android

import android.content.ComponentName
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import butter.droid.activities.ExternalVideoActivity
import butter.droid.activities.VideoPlayerActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProfileEntryProtectionTest {
    @Suppress("DEPRECATION")
    @Test fun onlyTheSanitizingVideoEntryIsExported() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val pm = context.packageManager
        assertTrue(pm.getActivityInfo(ComponentName(context, ExternalVideoActivity::class.java), 0).exported)
        assertFalse(pm.getActivityInfo(ComponentName(context, VideoPlayerActivity::class.java), 0).exported)
    }
}
