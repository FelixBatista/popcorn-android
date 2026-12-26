// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.presenters

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.BitmapDrawable
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.leanback.widget.BaseCardView
import androidx.leanback.widget.ImageCardView
import androidx.leanback.widget.Presenter
import androidx.palette.graphics.Palette
import butter.droid.base.providers.media.models.Media
import butter.droid.base.utils.AnimUtils
import butter.droid.tv.R
import com.squareup.picasso.Picasso
import com.squareup.picasso.Target

/** Presents catalog cards with lifecycle-aware image and palette loading. */
class MediaCardPresenter(context: Context) : Presenter() {
    private val width = context.resources.getDimensionPixelSize(R.dimen.card_width)
    private val height = context.resources.getDimensionPixelSize(R.dimen.card_height)
    private val border = ContextCompat.getColor(context, R.color.tv_poster_border)

    override fun onCreateViewHolder(parent: ViewGroup): ViewHolder {
        val card = object : CustomImageCardView(parent.context) {
            private val imageBounds = Rect()
            private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

            // Keep the focus outline on the poster while its title stays on the page background.
            override fun dispatchDraw(canvas: Canvas) {
                super.dispatchDraw(canvas)
                val image = mainImageView
                image.getDrawingRect(imageBounds)
                offsetDescendantRectToMyCoords(image, imageBounds)
                val density = resources.displayMetrics.density
                val stroke = density * if (hasFocus()) 3 else 1
                borderPaint.strokeWidth = stroke
                borderPaint.color = if (hasFocus()) ContextCompat.getColor(context, R.color.cinema_accent) else border
                val half = stroke / 2
                val radius = density * 12
                canvas.drawRoundRect(
                    imageBounds.left + half, imageBounds.top + half,
                    imageBounds.right - half, imageBounds.bottom - half, radius, radius, borderPaint
                )
            }

            override fun setSelected(selected: Boolean) {
                super.setSelected(selected)
                if (selected) (mainImageView.drawable as? BitmapDrawable)?.bitmap?.let { requestPalette(this, it) }
            }
        }
        card.setInfoAreaBackgroundColor(Color.TRANSPARENT)
        card.background = null
        card.mainImageView.background = GradientDrawable().apply {
            setColor(ContextCompat.getColor(parent.context, R.color.cinema_surface))
            cornerRadius = parent.resources.displayMetrics.density * 12
        }
        card.mainImageView.clipToOutline = true
        card.onFocusChangeListener = View.OnFocusChangeListener { view, _ -> view.invalidate() }
        card.isFocusable = true
        card.isFocusableInTouchMode = true
        return ViewHolder(card)
    }

    override fun onBindViewHolder(viewHolder: ViewHolder, item: Any) {
        val overview = item as MediaCardItem
        val card = viewHolder.view as CustomImageCardView
        cancel(card)
        card.customSelectedSwatch = null
        card.paletteRequested = false
        card.setMainImageDimensions(width, height)
        val media = overview.media
        if (overview.isLoadMore || overview.isLoading || media == null) {
            card.titleText = card.context.getString(
                if (overview.isLoadMore) butter.droid.base.R.string.plan3_more else R.string.loading
            )
            card.contentText = ""
            card.mainImageView.scaleType = ImageView.ScaleType.CENTER_INSIDE
            card.mainImageView.alpha = 1f
            card.setMainImage(ContextCompat.getDrawable(card.context, R.drawable.placeholder_inset))
            card.mainImageView.visibility = View.VISIBLE
            return
        }

        card.titleText = media.title.orEmpty()
        card.contentText = listOfNotNull(
            media.year?.takeIf(String::isNotBlank),
            media.genre?.takeIf(String::isNotBlank),
        ).joinToString("  ·  ")
        card.findViewById<TextView>(androidx.leanback.R.id.title_text)?.apply {
            setTextColor(ContextCompat.getColor(card.context, R.color.cinema_text))
            textSize = 16f
            gravity = Gravity.START
            typeface = Typeface.DEFAULT_BOLD
        }
        card.findViewById<TextView>(androidx.leanback.R.id.content_text)?.apply {
            setTextColor(ContextCompat.getColor(card.context, R.color.cinema_secondary))
            textSize = 13f
            gravity = Gravity.START
        }
        card.mainImageView.setPadding(0, 0, 0, 0)
        card.mainImageView.alpha = 1f
        card.mainImageView.scaleType = ImageView.ScaleType.CENTER_CROP
        card.mainImageView.visibility = View.INVISIBLE
        val url = media.fullImage?.takeIf(String::isNotBlank)
            ?: media.image?.takeIf(String::isNotBlank)
            ?: media.headerImage?.takeIf(String::isNotBlank)
        if (url == null) {
            placeholder(card)
            return
        }
        val target = object : Target {
            override fun onBitmapLoaded(bitmap: Bitmap, from: Picasso.LoadedFrom) {
                if (card.target !== this) return
                card.mainImageView.setImageBitmap(bitmap)
                AnimUtils.fadeIn(card.mainImageView)
                if (card.isSelected) requestPalette(card, bitmap)
            }

            override fun onBitmapFailed(error: Exception, drawable: Drawable?) {
                if (card.target === this) placeholder(card)
            }

            override fun onPrepareLoad(drawable: Drawable?) = Unit
        }
        card.target = target
        Picasso.get().load(url).resize(width, height).centerCrop().into(target)
    }

    private fun requestPalette(card: CustomImageCardView, bitmap: Bitmap) {
        val target = card.target ?: return
        if (card.paletteRequested) return
        card.paletteRequested = true
        Palette.from(bitmap).maximumColorCount(16).generate { palette ->
            if (card.target === target) {
                card.customSelectedSwatch = palette?.darkMutedSwatch
            }
        }
    }

    private fun placeholder(card: CustomImageCardView) {
        card.mainImageView.scaleType = ImageView.ScaleType.CENTER_INSIDE
        card.mainImageView.alpha = 0.65f
        val padding = (card.resources.displayMetrics.density * 28).toInt()
        card.mainImageView.setPadding(padding, padding, padding, padding)
        card.setMainImage(ContextCompat.getDrawable(card.context, R.drawable.placeholder_inset))
        AnimUtils.fadeIn(card.mainImageView)
    }

    private fun cancel(card: CustomImageCardView) {
        card.target?.let { Picasso.get().cancelRequest(it) }
        card.target = null
    }

    override fun onUnbindViewHolder(viewHolder: ViewHolder) {
        val card = viewHolder.view as CustomImageCardView
        cancel(card)
        card.customSelectedSwatch = null
        card.setBadgeImage(null)
        card.setMainImage(null)
    }

    open class CustomImageCardView : ImageCardView {
        constructor(context: Context) : super(context)
        constructor(context: Context, attrs: AttributeSet?) : super(context, attrs)
        constructor(context: Context, attrs: AttributeSet?, style: Int) : super(context, attrs, style)

        var customSelectedSwatch: Palette.Swatch? = null
        var paletteRequested = false
        var target: Target? = null

        init { setInfoVisibility(BaseCardView.CARD_REGION_VISIBLE_ALWAYS) }
    }

    class MediaCardItem {
        val media: Media?
        val isLoading: Boolean
        val isLoadMore: Boolean
        constructor(media: Media) { this.media = media; isLoading = false; isLoadMore = false }
        constructor(loading: Boolean, loadMore: Boolean = false) {
            media = null
            isLoading = loading
            isLoadMore = loadMore
        }
    }

    companion object {
        @JvmStatic fun convertMediaToOverview(items: List<Media>): List<MediaCardItem> = items.map(::MediaCardItem)
    }
}
