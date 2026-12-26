// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.activities

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import butter.droid.base.manager.youtube.YouTubeManager
import butter.droid.base.providers.media.models.Media

/** Opens a user-selected YouTube video on the TV. */
class TVTrailerPlayerActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) YouTubeManager().openVideo(this, intent.getStringExtra(LOCATION))
        finish()
    }

    companion object {
        const val LOCATION = "stream_url"
        const val DATA = "video_data"

        @JvmStatic fun startActivity(context: Context, url: String?, media: Media?): Intent =
            Intent(context, TVTrailerPlayerActivity::class.java).apply {
                putExtra(DATA, media)
                putExtra(LOCATION, url)
                context.startActivity(this)
            }
    }
}
