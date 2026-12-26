// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.fragments.dialog

import android.app.Dialog
import android.content.Context
import android.content.DialogInterface
import android.os.Bundle
import android.view.ContextThemeWrapper
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.DialogFragment
import butter.droid.MobileButterApplication
import butter.droid.R
import butter.droid.activities.MediaDetailActivity
import butter.droid.base.manager.provider.ProviderManager
import butter.droid.base.providers.media.TVProvider
import butter.droid.base.providers.media.models.Episode
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Show
import butter.droid.base.torrent.DownloadItem
import butter.droid.base.torrent.Magnet
import butter.droid.base.torrent.StreamInfo
import butter.droid.base.utils.LibraryStore
import butter.droid.base.utils.LocaleUtils
import butter.droid.base.utils.PixelUtils
import butter.droid.base.utils.ThreadUtils
import butter.droid.ui.StreamPicker
import butter.droid.ui.SubtitleSelector
import butter.droid.widget.BottomSheetScrollView
import com.squareup.picasso.Picasso
import okhttp3.Call
import java.text.SimpleDateFormat
import java.util.Date

/** Episode sheet with stream and subtitle selection. */
class EpisodeDialogFragment : DialogFragment() {
    private lateinit var providers: ProviderManager
    private var show: Show? = null
    private var episode: Episode? = null
    private var picker: StreamPicker? = null
    private var subtitle: String? = null
    private var magnet: Magnet? = null
    private var magnetUrl: String? = null
    private var opened = false
    private var closing = false
    private var touching = false
    private var streamRequest = false
    private var streamCall: Call? = null
    private var streamRequestId = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        providers = MobileButterApplication.getAppContext().component.providerManager()
        setStyle(STYLE_NO_FRAME, R.style.Theme_Dialog_Episode)
        isCancelable = false
        @Suppress("DEPRECATION")
        show = arguments?.getParcelable(EXTRA_SHOW)
        @Suppress("DEPRECATION")
        episode = arguments?.getParcelable(EXTRA_EPISODE)
        if (show == null || episode == null) dismissAllowingStateLoss()
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog = super.onCreateDialog(savedInstanceState).apply {
        setOnKeyListener { _, key, event ->
            if (key == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP) smoothDismiss()
                true
            } else false
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        LayoutInflater.from(ContextThemeWrapper(requireActivity(), R.style.Theme_Butter))
            .inflate(R.layout.fragment_dialog_episode, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val current = episode ?: return
        val currentShow = show ?: return
        val context = view.context
        val profile = LibraryStore.activeProfileId(context)
        fun canUseCurrent() = profile == LibraryStore.activeProfileId(context) &&
            LibraryStore.allows(context, currentShow, profile) && LibraryStore.allows(context, current, profile)
        val scroll = view.findViewById<BottomSheetScrollView>(R.id.scrollview)
        val placeholder = view.findViewById<View>(R.id.placeholder)
        placeholder.layoutParams = placeholder.layoutParams.apply { height = PixelUtils.getScreenHeight(requireActivity()) }
        placeholder.setOnClickListener { smoothDismiss() }
        val header = view.findViewById<ImageView>(R.id.header_image)
        val title = current.title?.takeIf(String::isNotEmpty) ?: getString(R.string.no_title_available)
        view.findViewById<TextView>(R.id.title).text = title
        header.contentDescription = title
        Picasso.get().load(current.headerImage).into(header)
        val aired = view.findViewById<TextView>(R.id.aired)
        aired.visibility = if (current.aired > 0) View.VISIBLE else View.GONE
        if (current.aired > 0) {
            val date = SimpleDateFormat("MMMM dd, yyyy", LocaleUtils.getCurrent()).format(Date(current.aired * 1000L))
            aired.text = getString(R.string.aired, date)
        }
        view.findViewById<TextView>(R.id.info).text = "S${current.season.toString().padStart(2, '0')}E${current.episode.toString().padStart(2, '0')}"
        val synopsis = view.findViewById<TextView>(R.id.synopsis)
        if (current.overview.isNullOrEmpty()) synopsis.setText(R.string.no_synopsis_available) else synopsis.text = current.overview
        synopsis.setOnClickListener {
            if (parentFragmentManager.findFragmentByTag("overlay_fragment") == null) {
                SynopsisDialogFragment().apply { arguments = Bundle().apply { putString("text", current.overview) } }
                    .show(parentFragmentManager, "overlay_fragment")
            }
        }
        val play = view.findViewById<ImageButton>(R.id.play_button)
        play.background = PixelUtils.changeDrawableColor(context, R.drawable.play_button_circle, currentShow.color)
        val openMagnet = view.findViewById<ImageButton>(R.id.magnet)
        fun select(choice: StreamPicker.Choice?) {
            val torrent = choice?.torrent
            if (torrent != null && torrent.url != magnetUrl) {
                magnetUrl = torrent.url
                magnet = Magnet(context, torrent.url)
            }
            openMagnet.visibility = if (torrent != null && magnet?.canOpen() == true) View.VISIBLE else View.GONE
        }
        fun info(choice: StreamPicker.Choice) = StreamInfo(
            current, currentShow, choice.torrent.url, choice.torrent.file, subtitle, choice.key
        )
        fun playChoice(choice: StreamPicker.Choice) {
            if (!canUseCurrent()) return
            val activity = activity as? MediaDetailActivity ?: return
            smoothDismiss()
            activity.playEpisodeStream(info(choice), currentShow)
        }
        val streams = StreamPicker(view, ::select, ::playChoice, ::canUseCurrent) { choice ->
            val service = (activity as? MediaDetailActivity)?.getTorrentService()
            if (service == null) Toast.makeText(context, R.string.download_service_unavailable, Toast.LENGTH_SHORT).show()
            else {
                service.enqueueDownload(DownloadItem.fromStreamInfo(info(choice), choice.torrent))
                Toast.makeText(context, R.string.download_queued, Toast.LENGTH_SHORT).show()
            }
        }
        picker = streams
        streams.onRequestStreams = {
            if (!streamRequest) loadStreams(view, currentShow, current, streams)
        }
        play.setOnClickListener {
            streams.current()?.let(::playChoice) ?: Toast.makeText(context, R.string.no_streams_available, Toast.LENGTH_SHORT).show()
        }
        openMagnet.setOnClickListener { if (canUseCurrent()) activity?.let { magnet?.open(it) } }
        SubtitleSelector(this, view, providers) { subtitle = it }.load(current)
        if (!current.torrents.isNullOrEmpty()) streams.setChoices(current.torrents)

        val threshold = PixelUtils.getPixelsFromDp(requireActivity(), 220)
        scroll.setListener(object : BottomSheetScrollView.Listener {
            override fun onScroll(scrollY: Int, direction: BottomSheetScrollView.Direction) = Unit
            override fun onTouch(touching: Boolean) {
                this@EpisodeDialogFragment.touching = touching
                if (!touching && opened && scroll.scrollY <= threshold) smoothDismiss()
            }
            override fun onScrollStart() = Unit
            override fun onScrollEnd() {
                if (!touching && opened && scroll.scrollY <= threshold) smoothDismiss()
            }
        })
        scroll.postDelayed({
            if (this.view === view && !closing) {
                scroll.animateScrollTo((PixelUtils.getScreenHeight(requireActivity()) / 3) * 2, ANIM_SPEED)
                scroll.postDelayed({ if (this.view === view && !closing) opened = true }, ANIM_SPEED.toLong())
            }
        }, 250)
    }

    private fun loadStreams(view: View, show: Show, episode: Episode, streamPicker: StreamPicker) {
        val provider = providers.getMediaProvider(ProviderManager.PROVIDER_TYPE_SHOW) as? TVProvider
        if (provider == null) {
            streamPicker.setLoadError()
            return
        }
        streamPicker.setLoading(true)
        streamRequest = true
        val requestId = ++streamRequestId
        streamCall = provider.getEpisodeStreams(show, episode, object : TVProvider.EpisodeStreamsCallback {
            override fun onSuccess(streams: Map<String, Media.Torrent>) = ThreadUtils.runOnUiThread {
                if (requestId != streamRequestId) return@runOnUiThread
                streamRequest = false
                streamCall = null
                if (this@EpisodeDialogFragment.view === view && isAdded) streamPicker.setChoices(streams)
            }

            override fun onFailure(e: Exception) = ThreadUtils.runOnUiThread {
                if (requestId != streamRequestId) return@runOnUiThread
                streamRequest = false
                streamCall = null
                if (this@EpisodeDialogFragment.view === view && isAdded) streamPicker.setLoadError()
            }
        })
    }

    fun smoothDismiss() {
        if (closing) return
        closing = true
        opened = false
        val scroll = view?.findViewById<BottomSheetScrollView>(R.id.scrollview)
        val bottom = context?.let { PixelUtils.getPixelsFromDp(it, 33) } ?: 0
        if (scroll == null || scroll.scrollY <= bottom) {
            dismissAllowingStateLoss()
            return
        }
        scroll.animateScrollTo(0, ANIM_SPEED)
        scroll.postDelayed({ if (isAdded) dismissAllowingStateLoss() }, ANIM_SPEED.toLong())
    }

    override fun onDismiss(dialog: DialogInterface) {
        cancelStreamRequest()
        super.onDismiss(dialog)
    }

    private fun cancelStreamRequest() {
        streamRequestId++
        streamCall?.cancel()
        streamCall = null
        streamRequest = false
    }

    override fun onDestroyView() {
        cancelStreamRequest()
        view?.findViewById<BottomSheetScrollView>(R.id.scrollview)?.setListener(null)
        view?.findViewById<ImageView>(R.id.header_image)?.let { Picasso.get().cancelRequest(it) }
        picker = null
        magnet = null
        magnetUrl = null
        subtitle = null
        opened = false
        touching = false
        super.onDestroyView()
    }

    companion object {
        const val EXTRA_EPISODE = "episode"
        const val EXTRA_SHOW = "show"
        private const val ANIM_SPEED = 200

        @JvmStatic fun newInstance(show: Show, episode: Episode) = EpisodeDialogFragment().apply {
            arguments = Bundle().apply {
                putParcelable(EXTRA_SHOW, show.forPlayback())
                putParcelable(EXTRA_EPISODE, episode)
            }
        }
    }
}
