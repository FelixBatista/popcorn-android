// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.vlc

import android.app.Activity
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView

/** Displays a local seek preview over the player while the user moves the timeline. */
class PlayerThumbnailPreview(activity: Activity, private val location: String) {
    private val container = activity.findViewById<FrameLayout>(android.R.id.content)
    private val loader = VideoThumbnailLoader(activity)
    private val density = activity.resources.displayMetrics.density
    private val image = ImageView(activity).apply {
        visibility = View.GONE
        scaleType = ImageView.ScaleType.FIT_CENTER
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    init {
        val params = FrameLayout.LayoutParams((160 * density).toInt(), (90 * density).toInt(),
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        params.bottomMargin = (120 * density).toInt()
        container.addView(image, params)
    }

    fun show(positionMs: Long) {
        loader.request(location, positionMs) { bitmap ->
            image.setImageBitmap(bitmap)
            image.visibility = if (bitmap == null) View.GONE else View.VISIBLE
        }
    }

    fun hide() {
        loader.cancel()
        image.visibility = View.GONE
        image.setImageDrawable(null)
    }

    fun close() {
        hide()
        loader.close()
        container.removeView(image)
    }
}
