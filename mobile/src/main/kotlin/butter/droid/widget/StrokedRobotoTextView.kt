// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.widget

import android.content.Context
import android.graphics.Canvas
import android.util.AttributeSet
import android.util.TypedValue
import androidx.appcompat.widget.AppCompatTextView
import butter.droid.base.widget.TextStroke

class StrokedRobotoTextView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null, style: Int = android.R.attr.textViewStyle) :
    AppCompatTextView(context, attrs, style) {
    private val stroke = TextStroke()
    fun setStrokeColor(color: Int) { stroke.color = color; invalidate() }
    fun setStrokeWidth(unit: Int, size: Int) { stroke.width = TypedValue.applyDimension(unit, size.toFloat(), resources.displayMetrics); invalidate() }
    override fun onDraw(canvas: Canvas) { stroke.drawOutline(this, canvas) { super.onDraw(canvas) } }
}
