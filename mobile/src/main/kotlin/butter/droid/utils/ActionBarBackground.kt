// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.utils

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.TransitionDrawable
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import butter.droid.R

/** Changes the toolbar background while preserving its system-window padding. */
class ActionBarBackground @JvmOverloads constructor(private val activity: AppCompatActivity, private val color: Int = Color.WHITE) {
    private val toolbar: View? = activity.findViewById(R.id.toolbar)

    private fun applyBackground(background: Drawable, fade: Boolean) {
        val old = toolbar?.background ?: ColorDrawable(ContextCompat.getColor(activity, R.color.primary))
        val next = if (fade) TransitionDrawable(arrayOf(old, background)).apply { isCrossFadeEnabled = true } else background
        if (toolbar != null) {
            val left = toolbar.paddingLeft
            val top = toolbar.paddingTop
            val right = toolbar.paddingRight
            val bottom = toolbar.paddingBottom
            toolbar.background = next
            toolbar.setPadding(left, top, right, bottom)
        } else activity.supportActionBar?.setBackgroundDrawable(next)
        if (next is TransitionDrawable) next.startTransition(500)
    }

    companion object {
        @JvmStatic fun getColoredBackground(color: Int): Drawable = ColorDrawable(color)
        @JvmStatic fun fadeOut(activity: AppCompatActivity) = ActionBarBackground(activity).apply {
            applyBackground(ColorDrawable(Color.TRANSPARENT), true)
        }
        @JvmStatic fun fadeIn(activity: AppCompatActivity, color: Int) = ActionBarBackground(activity, color).apply {
            applyBackground(ColorDrawable(this.color), true)
        }
        @JvmStatic @JvmOverloads fun changeColor(activity: AppCompatActivity, color: Int, fade: Boolean = true) =
            ActionBarBackground(activity, color).apply { applyBackground(ColorDrawable(this.color), fade) }
        @JvmStatic fun fadeDrawable(activity: AppCompatActivity, drawable: Drawable) = ActionBarBackground(activity).apply {
            applyBackground(drawable, true)
        }
    }
}
