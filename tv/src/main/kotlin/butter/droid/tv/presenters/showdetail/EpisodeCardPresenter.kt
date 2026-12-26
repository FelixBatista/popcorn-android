// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.presenters.showdetail

import android.view.ViewGroup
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
        val card = ImageCardView(parent.context).apply {
            setCardType(BaseCardView.CARD_TYPE_INFO_UNDER)
            setInfoVisibility(BaseCardView.CARD_REGION_VISIBLE_ALWAYS)
            isFocusable = true
            isFocusableInTouchMode = true
            setBackgroundColor(ContextCompat.getColor(context, R.color.default_background))
            setMainImageDimensions(width, height)
        }
        return ViewHolder(card)
    }

    override fun onBindViewHolder(viewHolder: ViewHolder, item: Any) {
        val episode = item as Episode
        val card = viewHolder.view as ImageCardView
        card.titleText = episode.title.orEmpty()
        card.contentText = card.context.getString(R.string.episode_number_format, episode.episode)
        card.setOnClickListener { listener?.onEpisodeClicked(episode) }
        val fallback = requireNotNull(ContextCompat.getDrawable(card.context, R.drawable.banner))
        Picasso.get().cancelRequest(card.mainImageView)
        card.setMainImage(fallback)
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
