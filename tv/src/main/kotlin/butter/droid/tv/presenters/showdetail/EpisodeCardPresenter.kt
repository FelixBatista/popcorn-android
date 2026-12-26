// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.presenters.showdetail

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.leanback.widget.BaseCardView
import androidx.leanback.widget.ImageCardView
import androidx.leanback.widget.Presenter
import butter.droid.base.providers.media.models.Episode
import butter.droid.tv.R
import com.squareup.picasso.Picasso

class EpisodeCardPresenter(context: android.content.Context) : Presenter() {
    private val width = context.resources.getDimensionPixelSize(R.dimen.card_thumbnail_width)
    private val height = context.resources.getDimensionPixelSize(R.dimen.card_thumbnail_height)
    private var listener: Listener? = null

    fun interface Listener { fun onEpisodeClicked(episode: Episode) }
    fun setOnClickListener(listener: Listener) { this.listener = listener }

    override fun onCreateViewHolder(parent: ViewGroup): ViewHolder {
        val card = object : ImageCardView(parent.context) {
            private val imageBounds = Rect()
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

            override fun dispatchDraw(canvas: Canvas) {
                super.dispatchDraw(canvas)
                mainImageView.getDrawingRect(imageBounds)
                offsetDescendantRectToMyCoords(mainImageView, imageBounds)
                val density = resources.displayMetrics.density
                val stroke = density * if (hasFocus()) 3 else 1
                paint.strokeWidth = stroke
                paint.color = ContextCompat.getColor(context, if (hasFocus()) R.color.cinema_accent else R.color.tv_poster_border)
                val half = stroke / 2
                val radius = density * 12
                canvas.drawRoundRect(
                    imageBounds.left + half, imageBounds.top + half,
                    imageBounds.right - half, imageBounds.bottom - half, radius, radius, paint
                )
            }
        }.apply {
            setCardType(BaseCardView.CARD_TYPE_INFO_UNDER)
            setInfoVisibility(BaseCardView.CARD_REGION_VISIBLE_ALWAYS)
            setInfoAreaBackgroundColor(Color.TRANSPARENT)
            background = null
            isFocusable = true
            isFocusableInTouchMode = true
            onFocusChangeListener = View.OnFocusChangeListener { view, _ -> view.invalidate() }
            setMainImageDimensions(width, height)
            mainImageView.background = GradientDrawable().apply {
                setColor(ContextCompat.getColor(parent.context, R.color.cinema_surface))
                cornerRadius = parent.resources.displayMetrics.density * 12
            }
            mainImageView.clipToOutline = true
            mainImageView.scaleType = ImageView.ScaleType.CENTER_CROP
            findViewById<TextView>(androidx.leanback.R.id.title_text)?.apply {
                setTextColor(ContextCompat.getColor(context, R.color.cinema_text))
                gravity = Gravity.START
                textSize = 16f
                typeface = Typeface.DEFAULT_BOLD
            }
            findViewById<TextView>(androidx.leanback.R.id.content_text)?.apply {
                setTextColor(ContextCompat.getColor(context, R.color.cinema_secondary))
                gravity = Gravity.START
                textSize = 13f
            }
        }
        return ViewHolder(card)
    }

    override fun onBindViewHolder(viewHolder: ViewHolder, item: Any) {
        val episode = item as Episode
        val card = viewHolder.view as ImageCardView
        card.titleText = episode.title.orEmpty()
        card.contentText = card.context.getString(R.string.episode_number_format, episode.episode)
        card.setOnClickListener { listener?.onEpisodeClicked(episode) }
        Picasso.get().cancelRequest(card.mainImageView)
        val fallback = R.drawable.tv_poster_placeholder
        card.setMainImage(ContextCompat.getDrawable(card.context, fallback), false)
        episode.image?.takeIf { it.isNotBlank() }?.let {
            Picasso.get().load(it).resize(width, height).centerCrop()
                .placeholder(fallback).error(fallback).into(card.mainImageView)
        }
    }

    override fun onUnbindViewHolder(viewHolder: ViewHolder) {
        val card = viewHolder.view as ImageCardView
        Picasso.get().cancelRequest(card.mainImageView)
        card.setOnClickListener(null)
        card.setMainImage(null)
    }
}
