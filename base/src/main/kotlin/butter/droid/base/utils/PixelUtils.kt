// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.utils

import android.content.Context
import android.content.res.Configuration
import android.graphics.Point
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.Drawable
import android.util.TypedValue
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.WindowManager
import androidx.core.content.ContextCompat

object PixelUtils {
    @JvmStatic fun getPixelsFromDp(context: Context, dp: Int) =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp.toFloat(), context.resources.displayMetrics).toInt()
    @JvmStatic fun getPixelsFromSp(context: Context, sp: Int) =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp.toFloat(), context.resources.displayMetrics).toInt()

    @JvmStatic fun changeDrawableColor(context: Context, resId: Int, color: Int): Drawable =
        requireNotNull(ContextCompat.getDrawable(context, resId)).mutate().apply {
            colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.MULTIPLY)
        }

    private fun systemDimension(context: Context, name: String): Int {
        val resources = context.resources
        val id = resources.getIdentifier(name, "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else 0
    }

    @JvmStatic fun getStatusBarHeight(context: Context) = systemDimension(context, "status_bar_height")
    @JvmStatic fun getNavigationBarHeight(context: Context): Int =
        if (KeyCharacterMap.deviceHasKey(KeyEvent.KEYCODE_BACK) || KeyCharacterMap.deviceHasKey(KeyEvent.KEYCODE_HOME)) 0
        else systemDimension(context, "navigation_bar_height")

    @Suppress("DEPRECATION")
    private fun screenSize(context: Context): Point {
        val manager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return Point().also { manager.defaultDisplay.getSize(it) }
    }

    @JvmStatic fun getScreenWidth(context: Context) = screenSize(context).x
    @JvmStatic fun getScreenHeight(context: Context) = screenSize(context).y
    @JvmStatic fun screenIsPortrait(context: Context) = context.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
    @JvmStatic fun isTablet(context: Context) = getScreenWidth(context) / context.resources.displayMetrics.density > 800
}
