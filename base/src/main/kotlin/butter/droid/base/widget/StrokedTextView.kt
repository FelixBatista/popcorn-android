// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.util.TypedValue
import android.widget.TextView

/** Draws an outline behind subtitle text. */
class StrokedTextView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null, style: Int = android.R.attr.textViewStyle) :
    TextView(context, attrs, style) {
    private val stroke = TextStroke()
    fun setStrokeColor(color: Int) { stroke.color = color; invalidate() }
    fun setStrokeWidth(unit: Int, size: Int) { stroke.width = TypedValue.applyDimension(unit, size.toFloat(), resources.displayMetrics); invalidate() }
    override fun onDraw(canvas: Canvas) { stroke.drawOutline(this, canvas) { super.onDraw(canvas) } }
}

/** Shared drawing helper for platform and AppCompat subtitle views. */
class TextStroke {
    var color = 0
    var width = 0f
    fun drawOutline(view: TextView, canvas: Canvas, drawText: () -> Unit) {
        val layout = view.layout
        if (width > 0f && layout != null) {
            val paint = view.paint
            val oldStyle = paint.style
            val oldWidth = paint.strokeWidth
            val oldColor = paint.color
            val save = canvas.save()
            try {
                canvas.translate(view.totalPaddingLeft.toFloat(), view.totalPaddingTop.toFloat())
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = width
                paint.color = color
                layout.draw(canvas)
            } finally {
                canvas.restoreToCount(save)
                paint.style = oldStyle
                paint.strokeWidth = oldWidth
                paint.color = oldColor
            }
        }
        drawText()
    }
}
