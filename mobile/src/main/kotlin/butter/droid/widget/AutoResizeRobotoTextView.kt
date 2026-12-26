// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.widget

import android.content.Context
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.AttributeSet
import android.util.TypedValue
import androidx.appcompat.widget.AppCompatTextView

/** Fits text within the view's measured content area using a bounded binary search. */
class AutoResizeRobotoTextView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = android.R.attr.textViewStyle,
) : AppCompatTextView(context, attrs, defStyleAttr) {
    private var ready = false
    private var minimum = 0f
    private var maximum = 0f
    private var cacheEnabled = true
    private data class Measurement(val text: String, val width: Int, val height: Int, val lines: Int,
        val minimum: Float, val maximum: Float, val spacing: Float, val extra: Float, val typeface: Any?)
    private var cached: Pair<Measurement, Int>? = null

    init {
        minimum = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, resources.displayMetrics)
        maximum = textSize
        ready = true
    }

    fun setMinTextSize(size: Float) { minimum = size.coerceAtLeast(1f); invalidateFit() }
    fun setEnableSizeCache(enabled: Boolean) { cacheEnabled = enabled; cached = null; fit() }

    override fun setTextSize(size: Float) = setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
    override fun setTextSize(unit: Int, size: Float) {
        if (!ready) { super.setTextSize(unit, size); return }
        maximum = TypedValue.applyDimension(unit, size, resources.displayMetrics)
        invalidateFit()
    }

    override fun setMaxLines(maxLines: Int) { super.setMaxLines(maxLines); invalidateFit() }
    override fun setLines(lines: Int) { super.setLines(lines); invalidateFit() }
    override fun setSingleLine(singleLine: Boolean) { super.setSingleLine(singleLine); invalidateFit() }
    override fun setSingleLine() { super.setSingleLine(); invalidateFit() }
    override fun setLineSpacing(add: Float, mult: Float) { super.setLineSpacing(add, mult); invalidateFit() }

    private fun invalidateFit() {
        if (!ready) return
        cached = null
        fit()
    }

    @Suppress("DEPRECATION")
    private fun fit() {
        if (!ready) return
        val w = width - compoundPaddingLeft - compoundPaddingRight
        val h = height - compoundPaddingTop - compoundPaddingBottom
        if (w <= 0 || h <= 0) return
        val text = text?.toString().orEmpty()
        val key = Measurement(text, w, h, maxLines, minimum, maximum, lineSpacingMultiplier, lineSpacingExtra, typeface)
        val size = cached?.takeIf { cacheEnabled && it.first == key }?.second ?: run {
            val measure = TextPaint(paint)
            fun fits(candidate: Int): Boolean {
                measure.textSize = candidate.toFloat()
                val layout = StaticLayout(text, measure, w, Layout.Alignment.ALIGN_NORMAL,
                    lineSpacingMultiplier, lineSpacingExtra, includeFontPadding)
                return (maxLines <= 0 || layout.lineCount <= maxLines) &&
                    layout.height <= h && (0 until layout.lineCount).all { layout.getLineWidth(it) <= w + 1f }
            }
            var low = minimum.toInt().coerceAtLeast(1).coerceAtMost(maximum.toInt().coerceAtLeast(1))
            var high = maximum.toInt().coerceAtLeast(low)
            var best = low
            while (low <= high) {
                val mid = low + (high - low) / 2
                if (fits(mid)) { best = mid; low = mid + 1 } else high = mid - 1
            }
            if (cacheEnabled) cached = key to best
            best
        }
        if (textSize != size.toFloat()) super.setTextSize(TypedValue.COMPLEX_UNIT_PX, size.toFloat())
    }

    override fun onTextChanged(text: CharSequence?, start: Int, lengthBefore: Int, lengthAfter: Int) {
        super.onTextChanged(text, start, lengthBefore, lengthAfter)
        invalidateFit()
    }
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != oldw || h != oldh) invalidateFit()
    }
}
