// Copyright 2012 Google Inc. Licensed under the Apache License, Version 2.0.
// See third_party/Apache-2.0.txt.
package butter.droid.utils

import android.graphics.Rect
import android.view.Gravity
import android.view.View
import android.widget.Toast

/** Long-press tooltips for icon-only controls. */
object CheatSheet {
    @JvmStatic fun setup(view: View) { view.setOnLongClickListener { show(it, it.contentDescription) } }
    @JvmStatic fun setup(view: View, textResId: Int) { view.setOnLongClickListener { show(it, it.context.getString(textResId)) } }
    @JvmStatic fun setup(view: View, text: CharSequence) { view.setOnLongClickListener { show(it, text) } }
    @JvmStatic fun remove(view: View) { view.setOnLongClickListener(null) }

    @Suppress("DEPRECATION")
    private fun show(view: View, text: CharSequence?): Boolean {
        if (text.isNullOrEmpty()) return false
        val position = IntArray(2)
        val frame = Rect()
        view.getLocationOnScreen(position)
        view.getWindowVisibleDisplayFrame(frame)
        val metrics = view.resources.displayMetrics
        val toastHeight = (48 * metrics.density).toInt()
        val y = if (position[1] - frame.top < toastHeight) position[1] - frame.top + view.height
            else position[1] - frame.top - toastHeight
        Toast.makeText(view.context, text, Toast.LENGTH_SHORT).apply {
            setGravity(Gravity.TOP or Gravity.CENTER_HORIZONTAL, position[0] + view.width / 2 - metrics.widthPixels / 2, y)
        }.show()
        return true
    }
}
