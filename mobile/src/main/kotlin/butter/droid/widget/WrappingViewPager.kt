// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.widget

import android.content.Context
import android.util.AttributeSet
import android.view.View
import androidx.viewpager.widget.ViewPager
import kotlin.math.abs

/** Measures the currently visible page to fit its content. */
class WrappingViewPager @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : ViewPager(context, attrs) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val center = scrollX + measuredWidth / 2
        val page = (0 until childCount).map { getChildAt(it) }
            .filter { it.visibility != View.GONE && (it.layoutParams as? LayoutParams)?.isDecor != true }
            .minByOrNull { abs((it.left + it.right) / 2 - center) }
        if (page == null) { super.onMeasure(widthMeasureSpec, heightMeasureSpec); return }
        page.measure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        val desired = maxOf(page.measuredHeight, suggestedMinimumHeight)
        val height = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) heightMeasureSpec
            else MeasureSpec.makeMeasureSpec(resolveSize(desired, heightMeasureSpec), MeasureSpec.EXACTLY)
        super.onMeasure(widthMeasureSpec, height)
    }
    override fun onPageScrolled(position: Int, offset: Float, offsetPixels: Int) {
        super.onPageScrolled(position, offset, offsetPixels)
        if (offset == 0f) requestLayout()
    }
}
