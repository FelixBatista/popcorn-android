// Copyright 2014 Google Inc. Licensed under the Apache License, Version 2.0.
// See third_party/Apache-2.0.txt.
package butter.droid.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.widget.FrameLayout
import butter.droid.R
import androidx.core.view.ViewCompat

/** Draws the configured foreground over system window insets. */
class ScrimInsetsFrameLayout @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {
    private val foregroundInsets: Drawable?
    private var insets: Rect? = null
    private val bounds = Rect()
    private var callback: OnInsetsCallback? = null

    fun interface OnInsetsCallback { fun onInsetsChanged(insets: Rect) }

    init {
        val attributes = context.obtainStyledAttributes(attrs, R.styleable.ScrimInsetsView, defStyleAttr, 0)
        foregroundInsets = try { attributes.getDrawable(R.styleable.ScrimInsetsView_insetForegroundColor) }
            finally { attributes.recycle() }
        setWillNotDraw(foregroundInsets == null)
    }

    fun setOnInsetsCallback(callback: OnInsetsCallback?) { this.callback = callback }

    @Suppress("DEPRECATION")
    override fun fitSystemWindows(insets: Rect): Boolean {
        this.insets = Rect(insets)
        setWillNotDraw(foregroundInsets == null)
        ViewCompat.postInvalidateOnAnimation(this)
        callback?.onInsetsChanged(Rect(insets))
        return true
    }

    override fun draw(canvas: Canvas) {
        super.draw(canvas)
        val edges = insets ?: return
        val drawable = foregroundInsets ?: return
        val save = canvas.save()
        canvas.translate(scrollX.toFloat(), scrollY.toFloat())
        fun drawEdge(left: Int, top: Int, right: Int, bottom: Int) {
            if (right <= left || bottom <= top) return
            bounds.set(left, top, right, bottom)
            drawable.bounds = bounds
            drawable.draw(canvas)
        }
        drawEdge(0, 0, width, edges.top)
        drawEdge(0, height - edges.bottom, width, height)
        drawEdge(0, edges.top, edges.left, height - edges.bottom)
        drawEdge(width - edges.right, edges.top, width, height - edges.bottom)
        canvas.restoreToCount(save)
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); foregroundInsets?.callback = this }
    override fun onDetachedFromWindow() { foregroundInsets?.callback = null; super.onDetachedFromWindow() }
}
