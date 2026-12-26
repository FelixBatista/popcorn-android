// Copyright 2014 The Android Open Source Project. Licensed under Apache-2.0.
// See third_party/Apache-2.0.txt.
package butter.droid.adapters.decorators

import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.view.View
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

class DividerItemDecoration : RecyclerView.ItemDecoration {
    private val divider: Drawable?
    private var orientation: Int
    constructor(context: Context, orientation: Int) {
        val attrs = context.obtainStyledAttributes(intArrayOf(android.R.attr.listDivider))
        divider = try { attrs.getDrawable(0) } finally { attrs.recycle() }
        this.orientation = checked(orientation)
    }
    constructor(context: Context, orientation: Int, drawableId: Int) {
        divider = ContextCompat.getDrawable(context, drawableId)
        this.orientation = checked(orientation)
    }
    fun setOrientation(orientation: Int) { this.orientation = checked(orientation) }
    override fun onDraw(canvas: Canvas, parent: RecyclerView, state: RecyclerView.State) {
        val d = divider ?: return
        for (i in 0 until parent.childCount) {
            val child = parent.getChildAt(i)
            val lp = child.layoutParams as? RecyclerView.LayoutParams ?: continue
            if (orientation == VERTICAL_LIST) {
                val top = child.bottom + lp.bottomMargin
                d.setBounds(parent.paddingLeft, top, parent.width - parent.paddingRight, top + d.intrinsicHeight.coerceAtLeast(0))
            } else {
                val left = child.right + lp.rightMargin
                d.setBounds(left, parent.paddingTop, left + d.intrinsicWidth.coerceAtLeast(0), parent.height - parent.paddingBottom)
            }
            d.draw(canvas)
        }
    }
    override fun getItemOffsets(outRect: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
        val d = divider
        if (orientation == VERTICAL_LIST) outRect.set(0, 0, 0, d?.intrinsicHeight?.coerceAtLeast(0) ?: 0)
        else outRect.set(0, 0, d?.intrinsicWidth?.coerceAtLeast(0) ?: 0, 0)
    }
    companion object {
        const val HORIZONTAL_LIST = LinearLayoutManager.HORIZONTAL
        const val VERTICAL_LIST = LinearLayoutManager.VERTICAL
        private fun checked(value: Int): Int {
            require(value == HORIZONTAL_LIST || value == VERTICAL_LIST) { "Invalid orientation" }
            return value
        }
    }
}
