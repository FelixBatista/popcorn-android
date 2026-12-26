// SPDX-License-Identifier: GPL-3.0-or-later

package org.popcorntime.android.tv

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.providers.media.models.Episode
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Show
import butter.droid.base.utils.PrefUtils
import butter.droid.tv.R
import butter.droid.tv.activities.TVPreferencesActivity
import butter.droid.tv.ui.TVStreamPicker
import butter.droid.tv.utils.TVStreamAccess
import okhttp3.OkHttpClient
import okhttp3.Request
import org.popcorntime.shared.LibraryProfile
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TVStreamPickerTest {
    private fun torrent(seeds: Int, quality: String = "1080p") = Media.Torrent(
        "magnet:?xt=urn:btih:0000000000000000000000000000000000000000",
        "synthetic.mp4", seeds, 2, "", "Synthetic stream $seeds", quality, "test", 1024L
    )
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
    private fun location(view: View) = IntArray(2).also(view::getLocationOnScreen)

    private fun indicatorColor(view: View): Int {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        return bitmap.getPixel(bitmap.width / 2, bitmap.height / 2).also { bitmap.recycle() }
    }

    private fun quality(buttons: LinearLayout, label: String) =
        (0 until buttons.childCount).map(buttons::getChildAt).first { it.tag == label }

    private fun assertAnchoredBelow(anchor: View, content: View) {
        assertNotSame(anchor.rootView, content.rootView)
        assertTrue("Dropdown must be below its own header", location(content)[1] >= location(anchor)[1] + anchor.height - 2)
    }

    @Test fun independentDropdownsFetchRetryAndPageInHealthOrder() {
        lateinit var picker: TVStreamPicker
        lateinit var buttons: LinearLayout
        lateinit var firstAnchor: View
        var requests = 0
        ActivityScenario.launch(TVPreferencesActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                picker = TVStreamPicker(activity, "Synthetic movie", onRequest = { requests++; null }, onPlay = {})
                val dialog = requireNotNull(picker.show())
                buttons = dialog.findViewById(R.id.tv_stream_quality_buttons)!!
            }
            awaitUi {
                var ready = false
                scenario.onActivity { ready = buttons.isLaidOut && buttons.width > 0 }
                ready
            }
            scenario.onActivity {
                firstAnchor = quality(buttons, "1080p")
                assertNull(picker.activeDropdown)
                assertEquals(0, requests)
                firstAnchor.performClick()
                assertEquals(1, requests)
                assertTrue(picker.activeDropdown!!.isShowing)
                picker.setError()
                picker.activeDropdown!!.contentView.findViewById<View>(R.id.tv_stream_retry)!!.performClick()
                assertEquals(2, requests)
                val streams = (0..10).associate { "1080p ($it)" to torrent(it) } +
                    mapOf("2160p" to torrent(9, "2160p"))
                picker.setStreams(streams)
                val rows = picker.activeDropdown!!.contentView.findViewById<LinearLayout>(R.id.tv_stream_rows)!!
                assertEquals(7, rows.childCount)
                assertTrue(rows.getChildAt(0).contentDescription.toString().contains("Synthetic stream 10"))
            }
            awaitUi {
                var ready = false
                scenario.onActivity {
                    ready = picker.activeDropdown?.contentView?.findViewById<View>(R.id.tv_stream_metadata)
                        ?.let { it.isLaidOut && it.width > 0 } == true
                }
                ready
            }
            scenario.onActivity {
                val popup = picker.activeDropdown!!
                assertAnchoredBelow(firstAnchor, popup.contentView)
                val rows = popup.contentView.findViewById<LinearLayout>(R.id.tv_stream_rows)!!
                val first = rows.getChildAt(0)
                val dot = first.findViewById<View>(R.id.tv_stream_health)!!
                val metadata = first.findViewById<TextView>(R.id.tv_stream_metadata)!!
                assertTrue(metadata.text.toString().contains("10"))
                assertTrue(location(dot)[0] < location(metadata)[0])
                val green = indicatorColor(dot)
                val red = indicatorColor(rows.getChildAt(6).findViewById(R.id.tv_stream_health))
                assertTrue(Color.green(green) > Color.red(green))
                assertTrue(Color.red(red) > Color.green(red))
                assertTrue(rows.getChildAt(6).requestFocus())
                assertEquals(11, rows.childCount)
                val secondAnchor = quality(buttons, "2160p")
                secondAnchor.performClick()
                assertFalse(popup.isShowing)
                assertEquals(2, requests)
                assertEquals(1, picker.activeDropdown!!.contentView.findViewById<LinearLayout>(R.id.tv_stream_rows)!!.childCount)
            }
            awaitUi {
                var ready = false
                scenario.onActivity { ready = picker.activeDropdown?.contentView?.isLaidOut == true }
                ready
            }
            scenario.onActivity {
                assertAnchoredBelow(quality(buttons, "2160p"), picker.activeDropdown!!.contentView)
                picker.dismiss()
            }
        }
    }

    @Test fun dismissCancelsOnlyThePickerRequest() {
        lateinit var picker: TVStreamPicker
        lateinit var pending: okhttp3.Call
        lateinit var unrelated: okhttp3.Call
        lateinit var buttons: LinearLayout
        ActivityScenario.launch(TVPreferencesActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val client = OkHttpClient()
                val request = Request.Builder().url("https://example.test/streams").build()
                pending = client.newCall(request)
                unrelated = client.newCall(request)
                picker = TVStreamPicker(activity, "Synthetic movie", onRequest = { pending }, onPlay = {})
                buttons = requireNotNull(picker.show()).findViewById(R.id.tv_stream_quality_buttons)!!
            }
            awaitUi {
                var ready = false
                scenario.onActivity { ready = buttons.isLaidOut && buttons.width > 0 }
                ready
            }
            scenario.onActivity {
                quality(buttons, "1080p").performClick()
                picker.dismiss()
                assertTrue(pending.isCanceled())
                assertFalse(unrelated.isCanceled())
            }
        }
    }

    @Test fun movieActionOpensDirectlyBelowItsAnchor() {
        lateinit var picker: TVStreamPicker
        lateinit var anchor: View
        var requests = 0
        ActivityScenario.launch(TVPreferencesActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                anchor = TextView(activity).apply { text = "Assistir em 4K" }
                activity.addContentView(anchor, FrameLayout.LayoutParams(200, 64))
                picker = TVStreamPicker(activity, "Synthetic movie", onRequest = { requests++; null }, onPlay = {})
            }
            awaitUi {
                var ready = false
                scenario.onActivity { ready = anchor.isLaidOut && anchor.height > 0 }
                ready
            }
            scenario.onActivity {
                assertEquals(0, requests)
                assertTrue(picker.showAt("2160p", anchor))
                assertEquals(1, requests)
                picker.setStreams(mapOf("2160p" to torrent(9, "2160p")))
            }
            awaitUi {
                var ready = false
                scenario.onActivity { ready = picker.activeDropdown?.contentView?.isLaidOut == true }
                ready
            }
            scenario.onActivity {
                val popup = picker.activeDropdown!!
                assertAnchoredBelow(anchor, popup.contentView)
                val row = popup.contentView.findViewById<View>(R.id.tv_stream_row)!!
                assertTrue(row.findViewById<TextView>(R.id.tv_stream_metadata).text.toString().contains("9"))
                picker.dismiss()
            }
        }
    }

    @Test fun preferredQualityComesFirstWithoutFetching() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val existed = PrefUtils.contains(context, Prefs.QUALITY_DEFAULT)
        val previous = PrefUtils.get(context, Prefs.QUALITY_DEFAULT, "720p")
        lateinit var picker: TVStreamPicker
        lateinit var buttons: LinearLayout
        var requests = 0
        try {
            PrefUtils.save(context, Prefs.QUALITY_DEFAULT, "1080p")
            ActivityScenario.launch(TVPreferencesActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    picker = TVStreamPicker(activity, "Synthetic movie", onRequest = { requests++; null }, onPlay = {})
                    buttons = requireNotNull(picker.show()).findViewById<LinearLayout>(R.id.tv_stream_quality_buttons)!!
                }
                awaitUi {
                    var ready = false
                    scenario.onActivity { ready = buttons.isLaidOut && buttons.width > 0 }
                    ready
                }
                scenario.onActivity {
                    try {
                        assertEquals("1080p", buttons.getChildAt(0).tag)
                        assertEquals("2160p", buttons.getChildAt(1).tag)
                        assertEquals(0, requests)
                        quality(buttons, "1080p").performClick()
                        assertEquals(1, requests)
                        picker.setStreams(mapOf(
                            "2160p" to torrent(10, "2160p"), "1080p" to torrent(10), "720p" to torrent(10, "720p")
                        ))
                        assertEquals("1080p", buttons.getChildAt(0).tag)
                        assertEquals("2160p", buttons.getChildAt(1).tag)
                    } finally {
                        picker.dismiss()
                    }
                }
            }
        } finally {
            if (existed) PrefUtils.save(context, Prefs.QUALITY_DEFAULT, previous)
            else PrefUtils.remove(context, Prefs.QUALITY_DEFAULT)
        }
    }

    @Test fun changingProfileWhileDropdownIsOpenDoesNotPlayStaleSelection() {
        var activeProfile = "first"
        val openingProfile = activeProfile
        var played = false
        lateinit var picker: TVStreamPicker
        lateinit var buttons: LinearLayout
        ActivityScenario.launch(TVPreferencesActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                picker = TVStreamPicker(
                    activity, "Synthetic movie", mapOf("1080p" to torrent(10)),
                    onRequest = { null }, canPlay = { activeProfile == openingProfile },
                    onPlay = { played = true },
                )
                buttons = requireNotNull(picker.show()).findViewById(R.id.tv_stream_quality_buttons)!!
            }
            awaitUi {
                var ready = false
                scenario.onActivity { ready = buttons.isLaidOut && buttons.width > 0 }
                ready
            }
            scenario.onActivity {
                quality(buttons, "1080p").performClick()
                activeProfile = "second"
                val row = picker.activeDropdown!!.contentView.findViewById<View>(R.id.tv_stream_row)!!
                row.performClick()
                assertFalse(played)
                assertNull(picker.activeDropdown)
                picker.dismiss()
            }
        }
    }

    @Test fun lateResultAfterProfileChangeIsDiscardedAndRequestCancelled() {
        var activeProfile = "first"
        val openingProfile = activeProfile
        lateinit var picker: TVStreamPicker
        lateinit var pending: okhttp3.Call
        lateinit var buttons: LinearLayout
        lateinit var dialog: android.app.AlertDialog
        ActivityScenario.launch(TVPreferencesActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                pending = OkHttpClient().newCall(Request.Builder().url("https://example.test/streams").build())
                picker = TVStreamPicker(
                    activity, "Synthetic movie", onRequest = { pending },
                    canPlay = { activeProfile == openingProfile }, onPlay = { fail("Unexpected playback") },
                )
                dialog = requireNotNull(picker.show())
                buttons = dialog.findViewById(R.id.tv_stream_quality_buttons)!!
            }
            awaitUi {
                var ready = false
                scenario.onActivity { ready = buttons.isLaidOut && buttons.width > 0 }
                ready
            }
            scenario.onActivity {
                quality(buttons, "1080p").performClick()
                assertNotNull(picker.activeDropdown)
                activeProfile = "second"
                picker.setStreams(mapOf("1080p" to torrent(10)))
                assertTrue(pending.isCanceled())
                assertFalse(dialog.isShowing)
                assertNull(picker.activeDropdown)
                assertNull(picker.show())
            }
        }
    }

    @Test fun allSourcesIncludesNonstandardResolutionsAndRetries() {
        lateinit var picker: TVStreamPicker
        lateinit var buttons: LinearLayout
        var requests = 0
        ActivityScenario.launch(TVPreferencesActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                picker = TVStreamPicker(activity, "Synthetic movie", onRequest = { requests++; null }, onPlay = {})
                buttons = requireNotNull(picker.showAll()).findViewById(R.id.tv_stream_quality_buttons)!!
                assertEquals(1, requests)
                picker.setError()
                buttons.findViewById<View>(R.id.tv_stream_retry)!!.performClick()
                assertEquals(2, requests)
                picker.setStreams(mapOf("576p" to torrent(10, "576p"), "4320p" to torrent(9, "4320p")))
                assertNotNull(quality(buttons, "576p"))
                assertNotNull(quality(buttons, "4320p"))
            }
            awaitUi {
                var ready = false
                scenario.onActivity { ready = buttons.isLaidOut && buttons.width > 0 }
                ready
            }
            scenario.onActivity {
                quality(buttons, "576p").performClick()
                val row = picker.activeDropdown!!.contentView.findViewById<View>(R.id.tv_stream_row)
                assertNotNull(row)
                assertEquals(2, requests)
                picker.dismiss()
            }
        }
    }

    @Test fun catalogHidesRestrictedAndUnratedTitlesForChildProfiles() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val child = LibraryProfile("test", "Child", true, 12)
        val allowed = Show().apply { ageRating = "10" }
        val restricted = Show().apply { ageRating = "18" }
        val unrated = Show()
        val titles = listOf(allowed, restricted, unrated)
        assertEquals(listOf(allowed), TVStreamAccess.catalog(context, titles, child))
        assertEquals(titles, TVStreamAccess.catalog(context, titles, LibraryProfile("adult", "Adult")))
    }

    @Test fun episodeRequiresBothShowAndEpisodeToBeAllowed() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val child = LibraryProfile("test", "Child", true, 12)
        val show = Show().apply { ageRating = "18" }
        val episode = Episode().apply { ageRating = "10" }
        assertFalse(TVStreamAccess.allowsEpisode(context, show, episode, child))
        show.ageRating = "12"
        assertTrue(TVStreamAccess.allowsEpisode(context, show, episode, child))
        episode.ageRating = "16"
        assertFalse(TVStreamAccess.allowsEpisode(context, show, episode, child))
        episode.ageRating = null
        assertFalse(TVStreamAccess.allowsEpisode(context, show, episode, child))
        assertTrue(TVStreamAccess.allowsEpisode(context, show, episode, LibraryProfile("adult", "Adult")))
    }

    @Test fun remoteRightMovesToTheNextResolutionDropdown() {
        lateinit var picker: TVStreamPicker
        lateinit var buttons: LinearLayout
        lateinit var first: android.widget.PopupWindow
        ActivityScenario.launch(TVPreferencesActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                picker = TVStreamPicker(
                    activity, "Synthetic movie",
                    mapOf("1080p" to torrent(10), "720p" to torrent(8, "720p")),
                    onRequest = { null }, onPlay = {},
                )
                buttons = requireNotNull(picker.show()).findViewById(R.id.tv_stream_quality_buttons)!!
            }
            awaitUi {
                var ready = false
                scenario.onActivity { ready = buttons.isLaidOut && buttons.width > 0 }
                ready
            }
            scenario.onActivity {
                buttons.getChildAt(0).performClick()
                first = picker.activeDropdown!!
                assertTrue(first.contentView.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT)))
            }
            awaitUi {
                var ready = false
                scenario.onActivity {
                    ready = picker.activeDropdown?.let { it !== first && it.contentView.isLaidOut } == true
                }
                ready
            }
            scenario.onActivity {
                assertFalse(first.isShowing)
                assertAnchoredBelow(buttons.getChildAt(1), picker.activeDropdown!!.contentView)
                picker.dismiss()
            }
        }
    }
}
