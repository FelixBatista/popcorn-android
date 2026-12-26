// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.fragments.dialog

import android.content.DialogInterface
import android.os.Bundle
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.DialogFragment
import butter.droid.MobileButterApplication
import butter.droid.R
import butter.droid.base.manager.provider.ProviderManager
import butter.droid.base.providers.media.MediaProvider
import butter.droid.base.providers.media.TVProvider
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Show
import butter.droid.base.utils.LibraryStore
import butter.droid.base.utils.ThreadUtils
import javax.inject.Inject

/** Loads details for a selected catalog entry and releases the request on cancellation. */
class LoadingDetailDialogFragment : DialogFragment() {
    @Inject lateinit var providers: ProviderManager
    private var request: MediaProvider? = null
    private var completed = false
    private var pending: Result<Media>? = null
    private var profileId: String? = null

    private fun isCurrentProfile(): Boolean {
        val host = context ?: return false
        return profileId != null && profileId == LibraryStore.activeProfileId(host)
    }

    interface Callback {
        fun onDetailLoadFailure()
        fun onDetailLoadSuccess(item: Media?)
        fun getCurrentList(): ArrayList<Media>
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MobileButterApplication.getAppContext().component.inject(this)
        setStyle(STYLE_NO_FRAME, R.style.Theme_Dialog_Transparent)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        LayoutInflater.from(ContextThemeWrapper(requireActivity(), R.style.Theme_Butter))
            .inflate(R.layout.fragment_loading_detail, container, false)

    @Suppress("DEPRECATION")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val callback = targetFragment as? Callback
        val list = callback?.getCurrentList()
        val position = arguments?.getInt(EXTRA_MEDIA, -1) ?: -1
        profileId = arguments?.getString(EXTRA_PROFILE)
        val selected = list?.getOrNull(position)
        if (callback == null || list == null || selected == null || !isCurrentProfile() ||
            !LibraryStore.allows(requireContext(), selected, profileId!!)) {
            pending = Result.failure(IllegalArgumentException("Invalid media selection"))
            return
        }
        val provider = providers.currentMediaProvider
        request = provider
        completed = false
        val listener = object : MediaProvider.Callback {
            override fun onSuccess(filters: MediaProvider.Filters?, items: ArrayList<Media>?) {
                val item = items?.firstOrNull()
                ThreadUtils.runOnUiThread {
                    if (request !== provider || !isCurrentProfile()) return@runOnUiThread
                    completed = true
                    pending = if (item != null) {
                        item.color = selected.color
                        Result.success(item)
                    } else Result.failure(IllegalStateException("Empty media details"))
                    deliver()
                }
            }
            override fun onFailure(e: Exception?) = ThreadUtils.runOnUiThread {
                if (request !== provider || !isCurrentProfile()) return@runOnUiThread
                completed = true
                pending = Result.failure(e ?: IllegalStateException("Could not load media details"))
                deliver()
            }
        }
        if (selected is Show && provider is TVProvider) provider.getDetailMetadata(list, position, listener)
        else provider.getDetail(list, position, listener)
    }

    @Suppress("DEPRECATION")
    private fun deliver() {
        val result = pending ?: return
        if (!isCurrentProfile()) { dismiss(); return }
        if (!isResumed || parentFragmentManager.isStateSaved) return
        val callback = targetFragment as? Callback
        pending = null
        dismiss()
        result.fold({ item ->
            if (LibraryStore.allows(requireContext(), item, profileId!!)) callback?.onDetailLoadSuccess(item)
        }, { callback?.onDetailLoadFailure() })
    }

    override fun onResume() {
        super.onResume()
        if (!isCurrentProfile()) dismiss() else deliver()
    }
    override fun onDismiss(dialog: DialogInterface) {
        if (!completed) request?.cancel()
        request = null
        super.onDismiss(dialog)
    }
    override fun onDestroyView() {
        if (!completed) request?.cancel()
        request = null
        super.onDestroyView()
    }

    companion object {
        const val EXTRA_MEDIA = "media_item"
        private const val EXTRA_PROFILE = "profile_id"
        @JvmStatic fun newInstance(position: Int, profile: String) = LoadingDetailDialogFragment().apply {
            arguments = Bundle().apply { putInt(EXTRA_MEDIA, position); putString(EXTRA_PROFILE, profile) }
        }
    }
}
