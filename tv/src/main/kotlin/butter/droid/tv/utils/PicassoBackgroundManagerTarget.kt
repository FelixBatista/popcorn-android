// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.utils

import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import androidx.leanback.app.BackgroundManager
import com.squareup.picasso.Picasso
import com.squareup.picasso.Target

class PicassoBackgroundManagerTarget(private val manager: BackgroundManager) : Target {
    override fun onBitmapLoaded(bitmap: Bitmap, from: Picasso.LoadedFrom) { manager.setBitmap(bitmap) }
    override fun onBitmapFailed(error: Exception, drawable: Drawable?) { manager.setDrawable(drawable) }
    override fun onPrepareLoad(drawable: Drawable?) = Unit
    override fun equals(other: Any?) = other is PicassoBackgroundManagerTarget && manager == other.manager
    override fun hashCode() = manager.hashCode()
}
