// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.profile

import androidx.leanback.widget.ArrayObjectAdapter
import androidx.leanback.widget.ItemBridgeAdapter
import androidx.leanback.widget.VerticalGridView
import butter.droid.tv.presenters.MediaCardPresenter

class ProfileJourneyActivity : ProfileJourneyBase() {
    override val tv = true
    override fun showCatalog() {
        val cards = ArrayObjectAdapter(MediaCardPresenter(this))
        cards.addAll(0, MediaCardPresenter.convertMediaToOverview(movies))
        setContentView(VerticalGridView(this).apply { adapter = ItemBridgeAdapter(cards) })
    }
}
