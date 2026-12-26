package org.popcorntime.android

import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import butter.droid.R
import butter.droid.activities.MediaDetailActivity
import butter.droid.base.providers.media.models.*
import butter.droid.fragments.dialog.EpisodeDialogFragment
import butter.droid.ui.StreamPicker
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DetailStreamsTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun torrent(seeds: Int = 10, quality: String = "480p") = Media.Torrent(
        "magnet:?xt=urn:btih:0000000000000000000000000000000000000000", "synthetic.mp4", seeds, 2,
        "0000000000000000000000000000000000000000", "Synthetic stream $seeds", quality, "test", 1024L)
    private fun intent(media: Media) = Intent(context, MediaDetailActivity::class.java).putExtra("media", media)

    private fun descendants(view: View): List<View> = listOf(view) +
        if (view is ViewGroup) (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()

    private fun quality(root: View, label: String): View = descendants(root.findViewById(R.id.stream_quality_buttons))
        .first { it is TextView && it.text.toString() == label }

    private fun rows(root: View) = descendants(root.findViewById(R.id.stream_list))
        .filter { it.id == R.id.stream_torrent_row }

    private fun assertPicker(root: View) {
        assertTrue(rows(root).isEmpty())
        quality(root, "480p").performClick()
        assertEquals(1, rows(root).size)
        assertNotNull(rows(root).single().findViewById<View>(R.id.stream_health_indicator))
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

    @Test fun sortsAndLoadsSevenStreamsAtATime() {
        val movie = Movie().apply {
            title = "Synthetic movie"
            val streams = hashMapOf<String, Media.Torrent>()
            for (seeds in 0..10) streams["1080p ($seeds)"] = torrent(seeds, "1080p")
            torrents = hashMapOf("en" to streams)
        }
        ActivityScenario.launch<MediaDetailActivity>(intent(movie)).use { scenario ->
            scenario.onActivity { activity ->
                activity.supportFragmentManager.executePendingTransactions()
                val root = activity.supportFragmentManager.findFragmentById(R.id.content)!!.requireView()
                assertTrue(rows(root).isEmpty())
                quality(root, "1080p").performClick()
                assertEquals(7, rows(root).size)
                assertTrue(descendants(rows(root).first()).any { it is TextView && it.text == "Synthetic stream 10" })
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity { activity ->
                activity.findViewById<ScrollView>(R.id.scrollview).apply {
                    scrollTo(0, Int.MAX_VALUE)
                }
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity { activity ->
                val root = activity.supportFragmentManager.findFragmentById(R.id.content)!!.requireView()
                assertEquals(11, rows(root).size)
            }
        }
    }

    @Test fun requestsOnlyAfterOpeningAndCanRetry() {
        ActivityScenario.launch<MediaDetailActivity>(intent(Movie().apply { title = "Synthetic movie" })).use { scenario ->
            scenario.onActivity { activity ->
                activity.supportFragmentManager.executePendingTransactions()
                val root = activity.supportFragmentManager.findFragmentById(R.id.content)!!.requireView()
                val picker = StreamPicker(root, {}, {}, {})
                var requests = 0
                picker.onRequestStreams = { requests++; picker.setLoading(true) }
                assertEquals(0, requests)
                quality(root, "1080p").performClick()
                assertEquals(1, requests)
                picker.setLoadError()
                root.findViewById<View>(R.id.stream_retry).performClick()
                assertEquals(2, requests)
                picker.setChoices(mapOf("1080p" to torrent(10, "1080p")))
                assertEquals(1, rows(root).size)
            }
        }
    }
}
