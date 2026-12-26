// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.tv.presenters

import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.leanback.widget.BaseCardView
import butter.droid.tv.R

class MoreCardView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, style: Int = R.style.Widget_Leanback_MoreCardViewStyle,
) : BaseCardView(context, attrs, style), View.OnFocusChangeListener {
    private val image: ImageView
    private val titleView: TextView
    init {
        LayoutInflater.from(context).inflate(R.layout.more_card_view, this, true)
        image = findViewById(R.id.main_image)
        titleView = findViewById(R.id.title_text)
        setBackgroundColor(ContextCompat.getColor(context, R.color.default_background))
        cardType = CARD_TYPE_INFO_UNDER
        infoVisibility = CARD_REGION_VISIBLE_ALWAYS
        isFocusable = true
        isFocusableInTouchMode = true
        onFocusChangeListener = this
    }
    fun setTitleText(text: CharSequence?) { titleView.text = text }
    fun getTitleText(): CharSequence = titleView.text
    fun setImageResource(resource: Int) { image.setImageResource(resource) }
    override fun hasOverlappingRendering() = false
    override fun onFocusChange(view: View, hasFocus: Boolean) {
        setBackgroundColor(ContextCompat.getColor(context, if (hasFocus) R.color.primary_dark else R.color.default_background))
    }
}
