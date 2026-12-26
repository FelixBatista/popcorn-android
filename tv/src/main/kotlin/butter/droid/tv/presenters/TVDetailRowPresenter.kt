// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.tv.presenters

import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.leanback.widget.Action
import androidx.leanback.widget.DetailsOverviewRow
import androidx.leanback.widget.OnActionClickedListener
import androidx.leanback.widget.RowPresenter
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.providers.media.models.Show
import butter.droid.tv.R
import butter.droid.tv.activities.TVMediaDetailActivity
import com.squareup.picasso.Callback
import com.squareup.picasso.Picasso

/** A web-style details panel whose actions remain native, focusable TV controls. */
class TVDetailRowPresenter(
    private val listener: OnActionClickedListener,
    private val isPrimary: (Action) -> Boolean,
    private val onPosterReady: () -> Unit,
) : RowPresenter() {
    init {
        setSelectEffectEnabled(false)
        setHeaderPresenter(null)
    }

    private class Holder(view: View) : ViewHolder(view) {
        val poster: ImageView = view.findViewById(R.id.detail_poster)
        val title: TextView = view.findViewById(R.id.detail_title)
        val metadata: TextView = view.findViewById(R.id.detail_metadata)
        val description: TextView = view.findViewById(R.id.detail_description)
        val scroll: HorizontalScrollView = view.findViewById(R.id.detail_actions_scroll)
        val actions: LinearLayout = view.findViewById(R.id.detail_actions)
    }

    override fun createRowViewHolder(parent: ViewGroup): ViewHolder =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.tv_detail_panel, parent, false))

    override fun onBindRowViewHolder(holder: ViewHolder, item: Any) {
        super.onBindRowViewHolder(holder, item)
        holder as Holder
        val row = item as DetailsOverviewRow
        val media = row.item as Media
        val context = holder.view.context
        holder.title.text = media.title.orEmpty()
        holder.metadata.text = listOfNotNull(
            media.year?.takeIf(String::isNotBlank),
            media.genre?.takeIf(String::isNotBlank),
            media.rating?.takeIf { it.isNotBlank() && it != "-1" }?.let { "★ $it" },
        ).joinToString("  ·  ")
        holder.metadata.visibility = if (holder.metadata.text.isNullOrBlank()) View.GONE else View.VISIBLE
        val synopsis = when (media) {
            is Movie -> media.synopsis
            is Show -> media.synopsis
            else -> null
        }?.takeIf { it.isNotBlank() && it != "No synopsis available" }
        holder.description.text = synopsis.orEmpty()
        holder.description.visibility = if (synopsis == null) View.GONE else View.VISIBLE
        holder.actions.removeAllViews()
        holder.scroll.scrollTo(0, 0)
        val density = context.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        for (index in 0 until row.actionsAdapter.size()) {
            val action = row.actionsAdapter.get(index) as? Action ?: continue
            val primary = isPrimary(action)
            val button = TextView(context).apply {
                text = listOfNotNull(action.label1, action.label2).filter { it.isNotBlank() }.joinToString(" · ")
                gravity = Gravity.CENTER
                textSize = 15f
                setTextColor(ContextCompat.getColor(context, if (primary) R.color.cinema_primary_text else R.color.cinema_text))
                background = ContextCompat.getDrawable(context, if (primary) R.drawable.tv_primary_focus else R.drawable.tv_glass_focus)
                setPadding(dp(16), 0, dp(16), 0)
                isFocusable = true
                isClickable = true
                setOnClickListener { listener.onActionClicked(action) }
            }
            holder.actions.addView(button, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(42)
            ).apply { marginEnd = dp(8) })
        }
        holder.scroll.visibility = if (holder.actions.childCount == 0) View.GONE else View.VISIBLE
        Picasso.get().cancelRequest(holder.poster)
        holder.poster.setImageDrawable(null)
        ViewCompat.setTransitionName(holder.poster, TVMediaDetailActivity.SHARED_ELEMENT_NAME)
        val url = media.fullImage?.takeIf(String::isNotBlank) ?: media.image?.takeIf(String::isNotBlank)
        if (url == null) {
            holder.poster.setImageResource(R.drawable.tv_poster_placeholder)
            onPosterReady()
        } else {
            Picasso.get().load(url).fit().centerCrop()
                .placeholder(R.drawable.tv_poster_placeholder).error(R.drawable.tv_poster_placeholder)
                .into(holder.poster, object : Callback {
                    override fun onSuccess() = onPosterReady()
                    override fun onError(e: Exception) = onPosterReady()
                })
        }
    }

    override fun onUnbindRowViewHolder(holder: ViewHolder) {
        holder as Holder
        Picasso.get().cancelRequest(holder.poster)
        holder.poster.setImageDrawable(null)
        holder.actions.removeAllViews()
        super.onUnbindRowViewHolder(holder)
    }
}
