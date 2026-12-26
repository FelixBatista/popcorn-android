// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.tv.presenters

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.leanback.widget.HeaderItem
import androidx.leanback.widget.Row
import androidx.leanback.widget.RowPresenter
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.providers.media.models.Show
import butter.droid.tv.R
import com.squareup.picasso.Picasso

/** A featured title above the catalog. Both actions participate in D-pad focus. */
class FeaturedRow(val media: Media?, val unavailable: Boolean = false, val inList: Boolean = false) :
    Row(HeaderItem(200, ""))

class FeaturedRowPresenter(
    private val open: (Media) -> Unit,
    private val retry: () -> Unit,
    private val search: () -> Unit,
    private val toggleList: (Media) -> Unit,
) : RowPresenter() {
    init { setSelectEffectEnabled(false) }

    private class Holder(view: View) : ViewHolder(view) {
        val posterFrame: FrameLayout = view.findViewById(R.id.featured_poster_frame)
        val artwork: ImageView = view.findViewById(R.id.featured_artwork)
        val title: TextView = view.findViewById(R.id.featured_title)
        val description: TextView = view.findViewById(R.id.featured_description)
        val action: TextView = view.findViewById(R.id.featured_action)
        val secondary: TextView = view.findViewById(R.id.featured_secondary)
    }

    override fun createRowViewHolder(parent: ViewGroup): ViewHolder =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.tv_featured_row, parent, false))

    override fun onBindRowViewHolder(holder: ViewHolder, item: Any) {
        super.onBindRowViewHolder(holder, item)
        holder as Holder
        val featured = item as FeaturedRow
        val media = featured.media
        val context = holder.view.context
        holder.title.textSize = if (media == null) 24f else 34f
        holder.title.text = media?.title ?: context.getString(
            if (featured.unavailable) butter.droid.base.R.string.movies_error else butter.droid.base.R.string.loading_movies
        )
        val description = when (media) {
            is Movie -> media.synopsis
            is Show -> media.synopsis
            else -> null
        }?.takeIf { it.isNotBlank() && it != "No synopsis available" }
        holder.description.text = description.orEmpty()
        holder.description.visibility = if (description == null) View.GONE else View.VISIBLE
        holder.action.visibility = if (media == null && !featured.unavailable) View.GONE else View.VISIBLE
        holder.action.setText(if (featured.unavailable) R.string.tv_retry else R.string.tv_view_details)
        holder.action.setOnClickListener { if (media != null) open(media) else if (featured.unavailable) retry() }
        holder.secondary.text = if (media == null) context.getString(R.string.search)
            else (if (featured.inList) "✓  " else "+  ") + context.getString(butter.droid.base.R.string.plan3_list)
        holder.secondary.contentDescription = if (media == null) null else context.getString(
            if (featured.inList) butter.droid.base.R.string.plan3_remove_list else butter.droid.base.R.string.plan3_add_list
        )
        holder.secondary.setOnClickListener { if (media == null) search() else toggleList(media) }

        Picasso.get().cancelRequest(holder.artwork)
        holder.artwork.setImageDrawable(null)
        val url = media?.fullImage?.takeIf(String::isNotBlank) ?: media?.image?.takeIf(String::isNotBlank)
        holder.posterFrame.visibility = if (url == null) View.GONE else View.VISIBLE
        if (url != null) Picasso.get().load(url).fit().centerCrop()
            .placeholder(R.drawable.tv_poster_placeholder).error(R.drawable.tv_poster_placeholder).into(holder.artwork)
    }

    override fun onUnbindRowViewHolder(holder: ViewHolder) {
        holder as Holder
        Picasso.get().cancelRequest(holder.artwork)
        holder.artwork.setImageDrawable(null)
        holder.action.setOnClickListener(null)
        holder.secondary.setOnClickListener(null)
        super.onUnbindRowViewHolder(holder)
    }
}
