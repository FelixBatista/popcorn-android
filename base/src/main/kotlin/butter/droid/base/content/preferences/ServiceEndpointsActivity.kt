// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.content.preferences

import android.app.Activity
import android.os.Bundle
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import butter.droid.base.R
import butter.droid.base.utils.LibraryStore
import kotlin.math.roundToInt

/** Settings shared by the phone and TV interfaces. */
class ServiceEndpointsActivity : Activity() {
    private lateinit var catalog: EditText
    private lateinit var streams: EditText
    private lateinit var anime: EditText
    private lateinit var subtitleKey: EditText
    private var padding = 0

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (LibraryStore.activeProfile(this).child) { finish(); return }
        padding = (24 * resources.displayMetrics.density).roundToInt()
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, padding)
        }
        setContentView(ScrollView(this).apply { addView(content) })
        label(content, R.string.service_endpoints_title, 24)
        label(content, R.string.service_endpoints_description, 16)
        catalog = input(content, R.string.service_catalog_label, ServiceEndpoints.catalog(this))
        streams = input(content, R.string.service_streams_label, ServiceEndpoints.streams(this))
        anime = input(content, R.string.service_anime_label, ServiceEndpoints.anime(this))
        subtitleKey = input(content, R.string.service_subtitle_key_label, ServiceEndpoints.subtitleKey(this)).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        fun button(label: Int, action: () -> Unit) {
            content.addView(Button(this).apply { setText(label); setOnClickListener { action() } })
        }
        button(R.string.service_endpoints_save, ::save)
        button(R.string.service_endpoints_reset) {
            catalog.setText(ServiceEndpoints.defaultCatalog())
            streams.setText(ServiceEndpoints.defaultStreams())
            anime.setText("")
            subtitleKey.setText("")
        }
        button(android.R.string.cancel, ::finish)
    }

    private fun label(parent: LinearLayout, id: Int, size: Int) {
        parent.addView(TextView(this).apply { setText(id); textSize = size.toFloat(); setPadding(0, padding / 3, 0, padding / 3) })
    }

    private fun input(parent: LinearLayout, label: Int, value: String): EditText {
        label(parent, label, 16)
        return EditText(this).apply {
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            contentDescription = getString(label)
            setText(value)
            parent.addView(this)
        }
    }

    private fun save() {
        if (LibraryStore.activeProfile(this).child) { finish(); return }
        val catalogUrl = ServiceEndpoints.normalize(catalog.text.toString())
        val streamUrl = ServiceEndpoints.normalize(streams.text.toString())
        val animeUrl = ServiceEndpoints.normalize(anime.text.toString())
        val invalid = when {
            catalogUrl == null -> catalog
            streamUrl == null -> streams
            animeUrl == null -> anime
            else -> null
        }
        if (invalid != null) {
            invalid.requestFocus()
            invalid.error = getString(R.string.service_endpoints_invalid)
            return
        }
        ServiceEndpoints.save(this, catalogUrl, streamUrl, animeUrl, subtitleKey.text.toString().trim())
        finish()
    }
}
