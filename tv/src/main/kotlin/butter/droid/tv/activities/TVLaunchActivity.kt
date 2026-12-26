// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.activities

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.torrent.StreamInfo
import butter.droid.base.torrent.TorrentSourceResolver
import butter.droid.base.utils.PrefUtils
import butter.droid.base.utils.LibraryStore
import butter.droid.tv.service.RecommendationScheduler

class TVLaunchActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (PrefUtils.get(this, Prefs.FIRST_RUN, true)) {
            TVWelcomeActivity.startActivity(this)
            finish()
            return
        }
        RecommendationScheduler.scheduleIfEnabled(this)
        val data = intent.data
        if (intent.action == Intent.ACTION_VIEW && data != null) {
            if (!LibraryStore.allows(this, null)) { finish(); return }
            TorrentSourceResolver.resolve(this, data) { location ->
                if (!LibraryStore.allows(this, null)) { finish(); return@resolve }
                TVStreamLoadingActivity.startActivity(this, StreamInfo(location))
                finish()
            }
        } else {
            TVMainActivity.startActivity(this)
            finish()
        }
    }
}
