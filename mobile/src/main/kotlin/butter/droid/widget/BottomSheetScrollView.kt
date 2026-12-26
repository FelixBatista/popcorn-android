// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.widget

import android.animation.ValueAnimator
import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.widget.ScrollView

/** Reports touch and scroll lifecycle events for the details sheet. */
class BottomSheetScrollView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0,
) : ScrollView(context, attrs, defStyleAttr) {
    enum class Direction { UP, DOWN }
    interface Listener {
        fun onScroll(scrollY: Int, direction: Direction)
        fun onTouch(touching: Boolean)
        fun onScrollStart()
        fun onScrollEnd()
    }
    private var listener: Listener? = null
    private var touching = false
    private var scrolling = false
    private var lastPosition = 0
    private var animation: ValueAnimator? = null
    private val checkStopped = object : Runnable {
        override fun run() {
            if (touching || !scrolling) return
            if (lastPosition == scrollY) {
                scrolling = false
                listener?.onScrollEnd()
            } else {
                lastPosition = scrollY
                postDelayed(this, 100)
            }
        }
    }

    init { setFadingEdgeLength(0) }
    fun setListener(listener: Listener?) { this.listener = listener }
    fun animateScrollTo(targetScrollY: Int, duration: Int) {
        animation?.cancel()
        animation = ValueAnimator.ofInt(scrollY, targetScrollY).apply {
            this.duration = duration.coerceAtLeast(0).toLong()
            addUpdateListener { scrollTo(0, it.animatedValue as Int) }
            start()
        }
    }
    override fun onScrollChanged(x: Int, y: Int, oldX: Int, oldY: Int) {
        super.onScrollChanged(x, y, oldX, oldY)
        if (!scrolling) { scrolling = true; listener?.onScrollStart() }
        if (y != oldY) listener?.onScroll(y, if (y > oldY) Direction.DOWN else Direction.UP)
        removeCallbacks(checkStopped)
        lastPosition = y
        postDelayed(checkStopped, 100)
    }
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { touching = true; listener?.onTouch(true); animation?.cancel() }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (touching) listener?.onTouch(false)
                touching = false
                removeCallbacks(checkStopped)
                postDelayed(checkStopped, 100)
            }
        }
        return super.onTouchEvent(event)
    }
    override fun overScrollBy(dx: Int, dy: Int, x: Int, y: Int, rangeX: Int, rangeY: Int, maxX: Int, maxY: Int, touch: Boolean) =
        super.overScrollBy(dx, dy, x, y, rangeX, rangeY, 0, 0, touch)
    override fun onDetachedFromWindow() {
        removeCallbacks(checkStopped)
        animation?.cancel()
        animation = null
        super.onDetachedFromWindow()
    }
}
