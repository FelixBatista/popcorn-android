// SPDX-License-Identifier: GPL-3.0-or-later

package org.popcorntime.android.tv

import android.view.View
import android.widget.LinearLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.providers.media.models.Media
import butter.droid.base.utils.PrefUtils
import butter.droid.tv.R
import butter.droid.tv.activities.TVPreferencesActivity
import butter.droid.tv.ui.TVStreamPicker
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TVStreamPickerTest {
    private fun torrent(seeds: Int) = Media.Torrent(
        "magnet:?xt=urn:btih:0000000000000000000000000000000000000000",
        "synthetic.mp4", seeds, 2, "", "Synthetic stream $seeds", "1080p", "test", 1024L
    )

    @Test fun requestsOnExpansionAndPagesInHealthOrder() {
        ActivityScenario.launch(TVPreferencesActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                var requests = 0
                val picker = TVStreamPicker(
                    activity, "Synthetic movie",
                    onRequest = { requests++; null },
                    onPlay = {},
                )
                val dialog = requireNotNull(picker.show())
                try {
                    val buttons = dialog.findViewById<LinearLayout>(R.id.tv_stream_quality_buttons)!!
                    val rows = dialog.findViewById<LinearLayout>(R.id.tv_stream_rows)!!
                    val quality = (0 until buttons.childCount).map(buttons::getChildAt)
                        .first { it.tag == "1080p" }
                    assertEquals(0, requests)
                    assertEquals(0, rows.childCount)
                    quality.performClick()
                    assertEquals(1, requests)
                    picker.setError()
                    dialog.findViewById<View>(R.id.tv_stream_retry)!!.performClick()
                    assertEquals(2, requests)

                    val streams = (0..10).associate { "1080p ($it)" to torrent(it) }
                    picker.setStreams(streams)
                    assertEquals(7, rows.childCount)
                    assertTrue(rows.getChildAt(0).contentDescription.toString().contains("Synthetic stream 10"))
                    assertNotNull(rows.getChildAt(0).findViewById<View>(R.id.tv_stream_health))
                    assertTrue(rows.getChildAt(6).requestFocus())
                    assertEquals(11, rows.childCount)
                } finally {
                    picker.dismiss()
                }
            }
        }
    }

    @Test fun dismissCancelsOnlyThePickerRequest() {
        ActivityScenario.launch(TVPreferencesActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val client = OkHttpClient()
                val request = Request.Builder().url("https://example.test/streams").build()
                val pending = client.newCall(request)
                val unrelated = client.newCall(request)
                val picker = TVStreamPicker(
                    activity, "Synthetic movie",
                    onRequest = { pending },
                    onPlay = {},
                )
                picker.show("1080p")
                picker.dismiss()
                assertTrue(pending.isCanceled())
                assertFalse(unrelated.isCanceled())
            }
        }
    }

    @Test fun preferredQualityComesFirstWithoutFetching() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val existed = PrefUtils.contains(context, Prefs.QUALITY_DEFAULT)
        val previous = PrefUtils.get(context, Prefs.QUALITY_DEFAULT, "720p")
        try {
            PrefUtils.save(context, Prefs.QUALITY_DEFAULT, "1080p")
            ActivityScenario.launch(TVPreferencesActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    var requests = 0
                    val picker = TVStreamPicker(
                        activity, "Synthetic movie",
                        onRequest = { requests++; null },
                        onPlay = {},
                    )
                    val dialog = requireNotNull(picker.show())
                    try {
                        val buttons = dialog.findViewById<LinearLayout>(R.id.tv_stream_quality_buttons)!!
                        assertEquals("1080p", buttons.getChildAt(0).tag)
                        assertEquals("2160p", buttons.getChildAt(1).tag)
                        assertEquals(0, requests)
                        buttons.getChildAt(0).performClick()
                        assertEquals(1, requests)
                        picker.setStreams(mapOf(
                            "2160p" to torrent(10).apply { quality = "2160p" },
                            "1080p" to torrent(10),
                            "720p" to torrent(10).apply { quality = "720p" },
                        ))
                        assertEquals("1080p", buttons.getChildAt(0).tag)
                        assertEquals("2160p", buttons.getChildAt(1).tag)
                        assertEquals("720p", buttons.getChildAt(2).tag)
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
}
