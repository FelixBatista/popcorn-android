package org.popcorntime.android

import android.content.Intent
import android.view.View
import android.widget.LinearLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import butter.droid.R
import butter.droid.activities.MediaDetailActivity
import butter.droid.base.providers.media.models.*
import butter.droid.fragments.dialog.EpisodeDialogFragment
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DetailStreamsTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun torrent() = Media.Torrent("magnet:?xt=urn:btih:0000000000000000000000000000000000000000",
        "synthetic.mp4", 10, 2, "0000000000000000000000000000000000000000", "Synthetic stream", "480p", "test", 1024L)
    private fun intent(media: Media) = Intent(context, MediaDetailActivity::class.java).putExtra("media", media)
    private fun assertPicker(root: View) {
        assertTrue(root.findViewById<LinearLayout>(R.id.stream_list).childCount >= 2)
        assertTrue(root.findViewById<View>(R.id.play_button).isEnabled)
    }

    @Test fun showsMovieStreams() {
        val movie = Movie().apply {
            title = "Synthetic movie"
            torrents = hashMapOf("en" to hashMapOf("480p" to torrent()))
        }
        ActivityScenario.launch<MediaDetailActivity>(intent(movie)).use { scenario ->
            scenario.onActivity { activity ->
                activity.supportFragmentManager.executePendingTransactions()
                assertPicker(activity.supportFragmentManager.findFragmentById(R.id.content)!!.requireView())
            }
        }
    }

    @Test fun showsEpisodeStreams() {
        val show = Show().apply { title = "Synthetic series"; imdbId = "synthetic" }
        val episode = Episode().apply {
            title = "Synthetic episode"; season = 1; this.episode = 1
            torrents!!["480p"] = torrent()
        }
        show.episodes.add(episode)
        ActivityScenario.launch<MediaDetailActivity>(intent(show)).use { scenario ->
            scenario.onActivity { activity ->
                val dialog = EpisodeDialogFragment.newInstance(show, episode)
                dialog.showNow(activity.supportFragmentManager, "episode_test")
                assertPicker(dialog.requireView())
                dialog.dismissNow()
            }
        }
    }
}
