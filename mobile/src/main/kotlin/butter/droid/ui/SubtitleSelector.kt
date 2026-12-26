// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.ui

import android.view.View
import androidx.fragment.app.Fragment
import butter.droid.R
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.manager.provider.ProviderManager
import butter.droid.base.providers.media.models.Episode
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.providers.subs.SubsProvider
import butter.droid.base.utils.LocaleUtils
import butter.droid.base.utils.LibraryStore
import org.popcorntime.shared.TrackLanguage
import butter.droid.base.utils.PrefUtils
import butter.droid.base.utils.StringUtils
import butter.droid.base.utils.ThreadUtils
import butter.droid.widget.OptionSelector

/** Loads subtitle languages for the lifetime of the fragment's current view. */
class SubtitleSelector(
    private val owner: Fragment,
    private val root: View,
    private val providers: ProviderManager,
    private val onSelected: (String) -> Unit,
) {
    private val selector = root.findViewById<OptionSelector>(R.id.subtitles)

    fun load(media: Media) {
        selector.setFragmentManager(owner.parentFragmentManager)
        selector.setTitle(R.string.subtitles)
        selector.setText(R.string.loading_subs)
        selector.isClickable = false
        val provider = providers.currentSubsProvider
        if (provider == null || !provider.isAvailable()) {
            selector.setText(R.string.no_subs_available)
            return
        }
        val callback = object : SubsProvider.Callback {
            override fun onSuccess(items: Map<String, String>?) = onUi {
                if (items.isNullOrEmpty()) {
                    selector.setText(R.string.no_subs_available)
                    return@onUi
                }
                media.subtitles = items.toMutableMap()
                val languages = listOf("no-subs") + items.keys.sorted()
                val names = languages.map { language ->
                    if (language == "no-subs") root.context.getString(R.string.no_subs)
                    else LocaleUtils.toLocale(language).let { it.getDisplayName(it) }
                }.toTypedArray()
                fun select(position: Int) {
                    val language = languages.getOrNull(position) ?: return
                    onSelected(language)
                    selector.setText(if (language == "no-subs") root.context.getString(R.string.no_subs)
                        else StringUtils.uppercaseFirst(names[position]))
                }
                selector.setData(names)
                selector.setListener { position, _ -> select(position) }
                val profile = LibraryStore.activeProfileId(root.context)
                val preferred = LibraryStore.getLanguage(root.context, profile, "subtitle")
                    ?.takeIf { it.isNotEmpty() } ?: PrefUtils.get(root.context, Prefs.SUBTITLE_DEFAULT, "en")
                val index = languages.indexOf(preferred).takeIf { it >= 0 }
                    ?: TrackLanguage.preferred(languages.drop(1), preferred)?.plus(1) ?: 0
                selector.setDefault(index)
                select(index)
                selector.isClickable = true
            }
            override fun onFailure(error: Exception?) = onUi {
                selector.setText(R.string.no_subs_available)
                selector.isClickable = false
            }
        }
        when (media) {
            is Movie -> provider.getList(media, callback)
            is Episode -> provider.getList(media, callback)
            else -> selector.setText(R.string.no_subs_available)
        }
    }

    private fun onUi(action: () -> Unit) {
        ThreadUtils.runOnUiThread { if (owner.isAdded && owner.view === root) action() }
    }
}
