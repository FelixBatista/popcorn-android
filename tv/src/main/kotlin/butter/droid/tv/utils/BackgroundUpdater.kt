// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.utils

import android.app.Activity
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import androidx.annotation.DrawableRes
import androidx.leanback.app.BackgroundManager
import com.squareup.picasso.Picasso

/** Debounces TV background loads as focus moves between cards. */
class BackgroundUpdater {
    private val handler = Handler(Looper.getMainLooper())
    private var manager: BackgroundManager? = null
    private var target: PicassoBackgroundManagerTarget? = null
    private var defaultBackground = 0
    private var pendingUrl: String? = null
    private val update = Runnable { updateBackground(pendingUrl) }

    fun initialise(activity: Activity, @DrawableRes defaultBackground: Int) {
        destroy()
        val background = BackgroundManager.getInstance(activity)
        background.attach(activity.window)
        manager = background
        target = PicassoBackgroundManagerTarget(background)
        this.defaultBackground = defaultBackground
    }

    fun updateBackgroundAsync(url: String?) {
        pendingUrl = url
        handler.removeCallbacks(update)
        handler.postDelayed(update, 300)
    }

    fun updateBackground(uri: String?) {
        handler.removeCallbacks(update)
        val current = target ?: return
        val request = if (uri.isNullOrEmpty()) Picasso.get().load(defaultBackground)
            else Picasso.get().load(uri).error(defaultBackground)
        request.into(current)
    }

    fun updateBackground(drawable: Drawable?) { manager?.setDrawable(drawable) }
    fun clearBackground() { manager?.setThemeDrawableResourceId(defaultBackground) }

    fun destroy() {
        handler.removeCallbacks(update)
        target?.let { Picasso.get().cancelRequest(it) }
        manager?.release()
        target = null
        manager = null
        pendingUrl = null
    }
}
