package org.popcorntime.android

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ScrollView
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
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
        "0000000000000000000000000000000000000000", "Synthetic stream $seeds", quality, "test", 1024L
    )
    private fun intent(media: Media) = Intent(context, MediaDetailActivity::class.java).putExtra("media", media)
    private fun idle() = InstrumentationRegistry.getInstrumentation().waitForIdleSync()
    private fun awaitUi(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 5_000
        do {
            idle()
            if (condition()) return
            SystemClock.sleep(25)
        } while (SystemClock.uptimeMillis() < deadline)
        throw AssertionError("Timed out waiting for the dropdown")
    }

    private fun descendants(view: View): List<View> = listOf(view) +
        if (view is ViewGroup) (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()

    private fun quality(root: View, label: String): View = descendants(root.findViewById(R.id.stream_quality_buttons))
        .first { it is TextView && it.text.toString() == label }

    private fun rows(content: View) = descendants(content).filter { it.id == R.id.stream_torrent_row }

    private fun scrollParent(view: View): ScrollView {
        var parent = view.parent
        while (parent != null) {
            if (parent is ScrollView) return parent
            parent = (parent as? View)?.parent
        }
        error("Dropdown has no scroll view")
    }

    private fun location(view: View) = IntArray(2).also(view::getLocationOnScreen)

    private fun indicatorColor(view: View): Int {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        return bitmap.getPixel(bitmap.width / 2, bitmap.height / 2).also { bitmap.recycle() }
    }

    private fun assertAnchoredBelow(anchor: View, content: View) {
        assertNotSame(anchor.rootView, content.rootView)
        val anchorLocation = location(anchor)
        val contentLocation = location(content)
        assertTrue("Dropdown must be below its own header", contentLocation[1] >= anchorLocation[1] + anchor.height - 2)
    }

    // The real detail screens own their pickers. Inspect the popup window to verify the integration.
    private fun openScreenDropdown(root: View) {
        assertTrue(WindowInspector.getGlobalWindowViews().none { it.findViewById<View>(R.id.stream_torrent_row) != null })
        val anchor = quality(root, "480p")
        anchor.requestRectangleOnScreen(Rect(0, 0, anchor.width, anchor.height), true)
        anchor.performClick()
    }

    private fun screenPopupRow() = WindowInspector.getGlobalWindowViews()
            .firstNotNullOfOrNull { it.findViewById<View>(R.id.stream_torrent_row) }

    private fun assertScreenDropdown() {
        val popupRow = screenPopupRow()
        assertNotNull(popupRow)
        assertNotNull(popupRow!!.findViewById<View>(R.id.stream_health_indicator))
        assertNotNull(popupRow.findViewById<View>(R.id.stream_seed_count_label))
    }

    @Test
    @SdkSuppress(minSdkVersion = 29)
    fun showsMovieStreamsInDropdown() {
        val movie = Movie().apply {
            title = "Synthetic movie"
            torrents = hashMapOf("en" to hashMapOf("480p" to torrent()))
        }
        ActivityScenario.launch<MediaDetailActivity>(intent(movie)).use { scenario ->
            scenario.onActivity { activity ->
                activity.supportFragmentManager.executePendingTransactions()
                openScreenDropdown(activity.supportFragmentManager.findFragmentById(R.id.content)!!.requireView())
            }
            awaitUi {
                var ready = false
                scenario.onActivity { ready = screenPopupRow()?.isAttachedToWindow == true }
                ready
            }
            scenario.onActivity { assertScreenDropdown() }
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = 29)
    fun showsEpisodeStreamsInDropdown() {
        val show = Show().apply { title = "Synthetic series"; imdbId = "synthetic" }
        val episode = Episode().apply {
            title = "Synthetic episode"; season = 1; this.episode = 1
            torrents!!["480p"] = torrent()
        }
        show.episodes.add(episode)
        lateinit var dialog: EpisodeDialogFragment
        ActivityScenario.launch<MediaDetailActivity>(intent(show)).use { scenario ->
            scenario.onActivity { activity ->
                dialog = EpisodeDialogFragment.newInstance(show, episode)
                dialog.showNow(activity.supportFragmentManager, "episode_test")
            }
            idle()
            scenario.onActivity {
                openScreenDropdown(dialog.requireView())
            }
            awaitUi {
                var ready = false
                scenario.onActivity { ready = screenPopupRow()?.isAttachedToWindow == true }
                ready
            }
            scenario.onActivity {
                assertScreenDropdown()
                dialog.dismissNow()
            }
        }
    }

    @Test
    fun independentAnchorsFetchRetryAndPageTheirOwnStreams() {
        lateinit var root: View
        lateinit var picker: StreamPicker
        var requests = 0
        ActivityScenario.launch<MediaDetailActivity>(intent(Movie().apply { title = "Synthetic movie" })).use { scenario ->
            scenario.onActivity { activity ->
                val host = FrameLayout(activity)
                activity.layoutInflater.inflate(R.layout.stream_picker_controls, host, true)
                host.addView(ImageButton(activity).apply { id = R.id.play_button; visibility = View.GONE })
                activity.addContentView(host, ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                ))
                root = host
                picker = StreamPicker(root, {}, {}, onDownload = {})
                picker.onRequestStreams = { requests++ }
            }
            idle()
            scenario.onActivity {
                assertNull(picker.activeDropdown)
                assertEquals(0, requests)
                quality(root, "4K").performClick()
                assertEquals(1, requests)
            }
            awaitUi {
                var ready = false
                scenario.onActivity { ready = picker.activeDropdown?.contentView?.isLaidOut == true }
                ready
            }
            scenario.onActivity {
                assertTrue(picker.activeDropdown!!.isShowing)
                picker.setLoadError()
                picker.activeDropdown!!.contentView.findViewById<View>(R.id.stream_retry).performClick()
                assertEquals(2, requests)
                val streams = (0..10).associate { "2160p ($it)" to torrent(it, "2160p") } +
                    mapOf("1080p" to torrent(9, "1080p"))
                picker.setChoices(streams)
                assertEquals(7, rows(picker.activeDropdown!!.contentView).size)
            }
            awaitUi {
                var ready = false
                scenario.onActivity {
                    ready = picker.activeDropdown?.contentView?.findViewById<View>(R.id.stream_seed_count_label)
                        ?.let { it.isLaidOut && it.width > 0 } == true
                }
                ready
            }
            scenario.onActivity {
                val popup = picker.activeDropdown!!
                val content = popup.contentView
                assertAnchoredBelow(quality(root, "4K"), content)
                val first = rows(content).first()
                val dot = first.findViewById<View>(R.id.stream_health_indicator)
                val seeds = first.findViewById<TextView>(R.id.stream_seed_count_label)
                assertTrue(seeds.text.toString().contains("10"))
                assertTrue(location(dot)[0] < location(seeds)[0])
                val green = indicatorColor(dot)
                val red = indicatorColor(rows(content)[6].findViewById(R.id.stream_health_indicator))
                assertTrue(Color.green(green) > Color.red(green))
                assertTrue(Color.red(red) > Color.green(red))
                scrollParent(first).scrollTo(0, Int.MAX_VALUE)
            }
            awaitUi {
                var ready = false
                scenario.onActivity { ready = rows(picker.activeDropdown!!.contentView).size == 11 }
                ready
            }
            scenario.onActivity {
                val firstPopup = picker.activeDropdown!!
                assertEquals(11, rows(firstPopup.contentView).size)
                quality(root, "1080p").performClick()
                assertFalse(firstPopup.isShowing)
                assertEquals(2, requests)
            }
            awaitUi {
                var ready = false
                scenario.onActivity { ready = picker.activeDropdown?.contentView?.isLaidOut == true }
                ready
            }
            scenario.onActivity {
                assertTrue(picker.activeDropdown!!.isShowing)
                assertEquals(1, rows(picker.activeDropdown!!.contentView).size)
                assertAnchoredBelow(quality(root, "1080p"), picker.activeDropdown!!.contentView)
                picker.activeDropdown!!.dismiss()
            }
        }
    }

    @Test
    fun recommendationAndRevokedProfileAccessAreRespected() {
        lateinit var root: View
        lateinit var picker: StreamPicker
        var allowed = true
        var plays = 0
        var downloads = 0
        ActivityScenario.launch<MediaDetailActivity>(intent(Movie().apply { title = "Synthetic movie" })).use { scenario ->
            scenario.onActivity { activity ->
                val host = FrameLayout(activity)
                activity.layoutInflater.inflate(R.layout.stream_picker_controls, host, true)
                host.addView(ImageButton(activity).apply { id = R.id.play_button; visibility = View.GONE })
                activity.addContentView(host, ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                ))
                root = host
                picker = StreamPicker(root, {}, { plays++ }, { allowed }, { downloads++ })
                picker.setChoices(mapOf(
                    "less-seeded" to torrent(2, "720p"),
                    "recommended" to torrent(10, "720p"),
                    "other-quality" to torrent(20, "1080p")
                ))
                quality(root, "720p").performClick()
            }
            awaitUi {
                var ready = false
                scenario.onActivity { ready = picker.activeDropdown?.contentView?.isLaidOut == true }
                ready
            }
            scenario.onActivity {
                val first = rows(picker.activeDropdown!!.contentView).first()
                assertEquals("recommended", picker.current()?.key)
                assertTrue(descendants(first).filterIsInstance<TextView>().any {
                    it.text.toString().startsWith(context.getString(R.string.plan3_recommended))
                })
                allowed = false
                assertNull(picker.current())
                first.performClick()
                assertEquals(0, plays)
                assertNull(picker.activeDropdown)
                allowed = true
                quality(root, "720p").performClick()
            }
            awaitUi {
                var ready = false
                scenario.onActivity { ready = picker.activeDropdown?.contentView?.isLaidOut == true }
                ready
            }
            scenario.onActivity {
                val first = rows(picker.activeDropdown!!.contentView).first()
                allowed = false
                descendants(first).filterIsInstance<ImageButton>().single().performClick()
                assertEquals(0, downloads)
                assertNull(picker.activeDropdown)
            }
        }
    }

}
