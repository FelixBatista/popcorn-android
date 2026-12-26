// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.adapters

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.TextView
import butter.droid.R
import butter.droid.base.providers.media.models.Episode

class EpisodeListAdapter(
    private val inflater: LayoutInflater, private val data: List<Episode>, private val color: Int
) : BaseAdapter() {
    private class Holder(view: View) {
        val number: TextView = view.findViewById(R.id.info)
        val title: TextView = view.findViewById(R.id.title)
    }

    override fun getCount() = data.size
    override fun getItem(position: Int) = data[position]
    override fun getItemId(position: Int) = position.toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val view = convertView ?: inflater.inflate(R.layout.episode_list_item, parent, false).also { it.tag = Holder(it) }
        val holder = view.tag as Holder
        val episode = getItem(position)
        if (episode.title.isNullOrEmpty()) holder.title.setText(R.string.no_title_available)
        else holder.title.text = episode.title
        holder.number.text = "E${episode.episode}"
        holder.number.setTextColor(color)
        return view
    }
}
