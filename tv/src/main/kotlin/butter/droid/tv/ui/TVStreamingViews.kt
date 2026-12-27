// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.tv.ui

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import butter.droid.base.providers.media.models.Media
import butter.droid.tv.R
import com.squareup.picasso.Picasso

/** TV controls share the web palette and retain a visible D-pad focus state. */
internal class TVStreamingViews(private val context: Context) {
    fun dp(value: Int): Int = (value * context.resources.displayMetrics.density + 0.5f).toInt()
    fun color(id: Int) = ContextCompat.getColor(context, id)

    fun label(value: String, size: Float, colorRes: Int = R.color.streaming_text, bold: Boolean = false) =
        TextView(context).apply {
            text = value
            textSize = size
            setTextColor(color(colorRes))
            if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            includeFontPadding = false
        }

    fun action(value: String, primary: Boolean = false, onClick: () -> Unit) =
        label(value, 16f, if (primary) R.color.streaming_primary_text else R.color.streaming_text, true).apply {
            gravity = Gravity.CENTER
            minHeight = dp(48)
            setPadding(dp(18), dp(10), dp(18), dp(10))
            background = ContextCompat.getDrawable(context,
                if (primary) R.drawable.streaming_primary else R.drawable.streaming_focus)
            setOnClickListener { onClick() }
            isFocusable = true
            isClickable = true
        }

    fun loadArt(image: ImageView, media: Media?) {
        Picasso.get().cancelRequest(image)
        image.setImageDrawable(null)
        val url = media?.headerImage?.takeIf(String::isNotBlank)
            ?: media?.fullImage?.takeIf(String::isNotBlank)
            ?: media?.image?.takeIf(String::isNotBlank) ?: return
        Picasso.get().load(url).fit().centerCrop().into(image)
    }

    fun scrim(): GradientDrawable = GradientDrawable(
        GradientDrawable.Orientation.LEFT_RIGHT,
        intArrayOf(color(R.color.streaming_background), 0xf210131d.toInt(), 0x9e10131d.toInt(), 0x2010131d),
    )

    fun addColumnChild(parent: LinearLayout, view: View, top: Int = 0) {
        parent.addView(view, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(top) })
    }

    fun addRowChild(parent: LinearLayout, view: View, end: Int = 8) {
        parent.addView(view, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { marginEnd = dp(end) })
    }
}

/** Featured title follows the selected catalog card and is also focusable with a remote. */
internal class TVFeaturedHeader(context: Context, private val onOpen: (Media) -> Unit) : FrameLayout(context) {
    private val ui = TVStreamingViews(context)
    private val artwork = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val heading = ui.label("", 29f, bold = true).apply { maxLines = 1 }
    private val description = ui.label("", 15f, R.color.streaming_muted).apply { maxLines = 2 }
    private val action = ui.action(context.getString(R.string.streaming_details), true) { selected?.let(onOpen) }
    private var selected: Media? = null

    init {
        setBackgroundColor(ui.color(R.color.streaming_background))
        addView(artwork, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(View(context).apply { background = ui.scrim() }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        val copy = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val screenWidth = resources.displayMetrics.widthPixels
        addView(copy, LayoutParams((screenWidth * .55f).toInt(), LayoutParams.MATCH_PARENT).apply {
            leftMargin = ui.dp(48)
        })
        ui.addColumnChild(copy, ui.label(context.getString(R.string.app_name), 13f, R.color.streaming_accent, true))
        ui.addColumnChild(copy, heading, 6)
        ui.addColumnChild(copy, description, 6)
        val actions = LinearLayout(context)
        ui.addRowChild(actions, action)
        ui.addColumnChild(copy, actions, 12)
        visibility = View.GONE
    }

    fun bind(media: Media?) {
        if (media == null || selected === media ||
            (selected?.videoId != null && selected?.videoId == media.videoId)) return
        selected = media
        heading.text = media.title.orEmpty()
        description.text = when (media) {
            is butter.droid.base.providers.media.models.Movie -> media.synopsis
            is butter.droid.base.providers.media.models.Show -> media.synopsis
            else -> null
        }?.takeIf(String::isNotBlank) ?: listOfNotNull(media.year, media.genre).joinToString(" · ")
        ui.loadArt(artwork, media)
        visibility = View.VISIBLE
    }

    fun clear() {
        Picasso.get().cancelRequest(artwork)
        artwork.setImageDrawable(null)
        selected = null
        heading.text = ""
        description.text = ""
        visibility = View.GONE
    }

    fun focusAction(): Boolean = visibility == View.VISIBLE && action.requestFocus()
    fun hasActionFocus(): Boolean = action.hasFocus()

    fun release() = clear()
}
