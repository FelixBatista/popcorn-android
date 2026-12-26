// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.widget

import android.content.Context
import android.util.AttributeSet
import android.view.ViewGroup
import android.widget.ScrollView
import butter.droid.R

class ObservableParallaxScrollView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyle: Int = android.R.attr.scrollViewStyle
) : ScrollView(context, attrs, defStyle) {
    enum class Direction { UP, DOWN }
    fun interface Listener { fun onScroll(scrollY: Int, direction: Direction) }

    private var listener: Listener? = null
    private val factor: Float
    private var overscrollEnabled = true

    init {
        val values = context.obtainStyledAttributes(attrs, R.styleable.ParallaxScrollView, defStyle, 0)
        try { factor = values.getFloat(R.styleable.ParallaxScrollView_parallax_factor, 1f).coerceAtLeast(1f) }
        finally { values.recycle() }
    }

    override fun onScrollChanged(left: Int, top: Int, oldLeft: Int, oldTop: Int) {
        super.onScrollChanged(left, top, oldLeft, oldTop)
        val content = getChildAt(0) as? ViewGroup
        content?.getChildAt(0)?.translationY = top * (1f - 1f / factor)
        if (top != oldTop) listener?.onScroll(top, if (top > oldTop) Direction.DOWN else Direction.UP)
    }

    fun setListener(value: Listener?) { listener = value }
    fun setOverScrollEnabled(enabled: Boolean) {
        overscrollEnabled = enabled
        overScrollMode = if (enabled) OVER_SCROLL_IF_CONTENT_SCROLLS else OVER_SCROLL_NEVER
    }
    fun isOverScrollEnabled() = overscrollEnabled
}
