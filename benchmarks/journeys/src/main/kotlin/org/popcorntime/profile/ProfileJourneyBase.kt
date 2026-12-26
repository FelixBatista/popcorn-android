// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.profile

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.torrent.StreamInfo
import java.io.File

/** Only included in the benchmark build. Exercises the real cards, detail and player offline. */
abstract class ProfileJourneyBase : Activity() {
    protected val movies = ArrayList<Media>().apply {
        repeat(30) { i -> add(Movie().apply { videoId = "profile-$i"; title = "Sample $i"; year = "2024" }) }
    }
    protected abstract fun showCatalog()
    protected abstract val tv: Boolean
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        when (intent.getStringExtra("journey")) {
            "catalog" -> showCatalog()
            "detail" -> {
                val name = if (tv) "butter.droid.tv.activities.TVMediaDetailActivity"
                    else "butter.droid.activities.MediaDetailActivity"
                startActivity(Intent().setClassName(packageName, name).putExtra(if (tv) "item" else "media", movies[0]))
                finish()
            }
            "player" -> {
                val file = File(filesDir, "plan1-benchmark/plan1-h264.mp4")
                check(file.isFile) { "Stage the synthetic fixture before generating a profile" }
                val name = if (tv) "butter.droid.tv.activities.TVVideoPlayerActivity"
                    else "butter.droid.activities.VideoPlayerActivity"
                val info = StreamInfo.forVideo(movies[0], Uri.fromFile(file).toString())
                val launch = Intent().setClassName(packageName, name)
                if (tv) launch.putExtra("stream_info", info)
                else launch.setAction(Intent.ACTION_VIEW).setData(Uri.fromFile(file))
                startActivity(launch)
                finish()
            }
            else -> finish()
        }
    }
}
