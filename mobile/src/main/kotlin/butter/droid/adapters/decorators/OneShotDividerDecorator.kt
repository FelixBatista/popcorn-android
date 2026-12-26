// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.adapters.decorators

import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.view.View
import androidx.recyclerview.widget.RecyclerView

class OneShotDividerDecorator(context: Context, private val position: Int) : RecyclerView.ItemDecoration() {
    private val divider = context.obtainStyledAttributes(intArrayOf(android.R.attr.listDivider)).let {
        try { it.getDrawable(0) } finally { it.recycle() }
    }
    override fun onDraw(canvas: Canvas, parent: RecyclerView, state: RecyclerView.State) {
        val d = divider ?: return
        for (i in 0 until parent.childCount) {
            val child = parent.getChildAt(i)
            if (parent.getChildAdapterPosition(child) != position) continue
            val lp = child.layoutParams as? RecyclerView.LayoutParams ?: return
            val top = child.bottom + lp.bottomMargin
            d.setBounds(parent.paddingLeft, top, parent.width - parent.paddingRight, top + d.intrinsicHeight.coerceAtLeast(0))
            d.draw(canvas)
            return
        }
    }
    override fun getItemOffsets(outRect: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
        outRect.set(0, 0, 0, if (parent.getChildAdapterPosition(view) == position) divider?.intrinsicHeight?.coerceAtLeast(0) ?: 0 else 0)
    }
}
