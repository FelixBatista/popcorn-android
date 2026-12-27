// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.tv.presenters

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.leanback.widget.HeaderItem
import androidx.leanback.widget.Row
import androidx.leanback.widget.RowPresenter
import butter.droid.base.providers.media.models.Media
import butter.droid.tv.R
import com.squareup.picasso.Picasso

/** A featured title above the catalog. The action participates in D-pad focus. */
class FeaturedRow(val media: Media?, val unavailable: Boolean = false) : Row(HeaderItem(200, ""))

class FeaturedRowPresenter(
    private val open: (Media) -> Unit,
    private val retry: () -> Unit,
    private val search: () -> Unit,
) : RowPresenter() {
    init { setSelectEffectEnabled(false) }

    private class Holder(view: View) : ViewHolder(view) {
        val artwork: ImageView = view.findViewById(R.id.featured_artwork)
        val title: TextView = view.findViewById(R.id.featured_title)
        val metadata: TextView = view.findViewById(R.id.featured_metadata)
        val action: TextView = view.findViewById(R.id.featured_action)
        val search: TextView = view.findViewById(R.id.featured_search)
    }

    override fun createRowViewHolder(parent: ViewGroup): ViewHolder =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.tv_featured_row, parent, false))

    override fun onBindRowViewHolder(holder: ViewHolder, item: Any) {
        super.onBindRowViewHolder(holder, item)
        holder as Holder
        val featured = item as FeaturedRow
        val media = featured.media
        val density = holder.view.resources.displayMetrics.density
        val params = holder.view.layoutParams
        if (params != null) {
            val height = ((if (media == null) 158 else 264) * density).toInt()
            if (params.height != height) {
                params.height = height
                holder.view.layoutParams = params
            }
        }
        holder.title.textSize = if (media == null) 24f else 32f
        holder.metadata.visibility = if (media == null) View.GONE else View.VISIBLE
        holder.title.text = media?.title ?: holder.view.context.getString(
            if (featured.unavailable) butter.droid.base.R.string.movies_error else butter.droid.base.R.string.loading_movies
        )
        holder.metadata.text = listOfNotNull(
            media?.year?.takeIf(String::isNotBlank),
            media?.genre?.takeIf(String::isNotBlank),
            media?.rating?.takeIf(String::isNotBlank)?.let { "★ $it" },
        ).joinToString("  ·  ")
        holder.action.visibility = if (media == null && !featured.unavailable) View.GONE else View.VISIBLE
        holder.action.setText(if (featured.unavailable) R.string.tv_retry else R.string.tv_view_details)
        holder.action.setOnClickListener { if (media != null) open(media) else if (featured.unavailable) retry() }
        holder.search.setOnClickListener { search() }
        Picasso.get().cancelRequest(holder.artwork)
        holder.artwork.setImageDrawable(null)
        val url = media?.headerImage?.takeIf(String::isNotBlank)
            ?: media?.fullImage?.takeIf(String::isNotBlank) ?: media?.image?.takeIf(String::isNotBlank)
        if (url != null) Picasso.get().load(url).fit().centerCrop().into(holder.artwork)
    }

    override fun onUnbindRowViewHolder(holder: ViewHolder) {
        holder as Holder
        Picasso.get().cancelRequest(holder.artwork)
        holder.artwork.setImageDrawable(null)
        holder.action.setOnClickListener(null)
        holder.search.setOnClickListener(null)
        super.onUnbindRowViewHolder(holder)
    }
}
