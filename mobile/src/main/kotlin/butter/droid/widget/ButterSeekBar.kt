// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.widget

import android.content.Context
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import androidx.appcompat.widget.AppCompatSeekBar

class ButterSeekBar @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null, style: Int = androidx.appcompat.R.attr.seekBarStyle) :
    AppCompatSeekBar(context, attrs, style) {
    fun getThumbDrawable(): Drawable? = thumb
}
