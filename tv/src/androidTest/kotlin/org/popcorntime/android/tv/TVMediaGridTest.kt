// SPDX-License-Identifier: GPL-3.0-or-later

package org.popcorntime.android.tv

import android.view.ContextThemeWrapper
import android.widget.FrameLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import butter.droid.tv.R
import butter.droid.tv.activities.TVPreferencesActivity
import butter.droid.tv.presenters.MediaCardPresenter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TVMediaGridTest {
    @Test fun loadMoreCardShowsLocalizedAction() {
        ActivityScenario.launch(TVPreferencesActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val item = MediaCardPresenter.MediaCardItem(false, loadMore = true)
                val themed = ContextThemeWrapper(activity, R.style.Theme_Butter_TV)
                val presenter = MediaCardPresenter(themed)
                val holder = presenter.onCreateViewHolder(FrameLayout(themed))
                presenter.onBindViewHolder(holder, item)
                val card = holder.view as MediaCardPresenter.CustomImageCardView
                assertTrue(item.isLoadMore)
                assertFalse(item.isLoading)
                assertEquals(activity.getString(butter.droid.base.R.string.plan3_more), card.titleText)
                presenter.onUnbindViewHolder(holder)
            }
        }
    }
}
