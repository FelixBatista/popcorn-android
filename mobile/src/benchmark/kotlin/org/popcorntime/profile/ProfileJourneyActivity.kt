// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.profile

import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import butter.droid.adapters.MediaGridAdapter

class ProfileJourneyActivity : ProfileJourneyBase() {
    override val tv = false
    override fun showCatalog() {
        setContentView(RecyclerView(this).apply {
            layoutManager = GridLayoutManager(this@ProfileJourneyActivity, 4)
            adapter = MediaGridAdapter(this@ProfileJourneyActivity, movies, 4)
        })
    }
}
