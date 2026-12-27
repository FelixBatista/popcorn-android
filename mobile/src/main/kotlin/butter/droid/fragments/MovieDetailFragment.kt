// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.fragments

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.RatingBar
import android.widget.TextView
import android.widget.Toast
import butter.droid.MobileButterApplication
import butter.droid.R
import butter.droid.activities.MediaDetailActivity
import butter.droid.activities.VideoPlayerActivity
import butter.droid.base.ButterApplication
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.manager.provider.ProviderManager
import butter.droid.base.manager.youtube.YouTubeManager
import butter.droid.base.providers.media.MoviesProvider
import butter.droid.base.providers.media.StreamOptions
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.torrent.DownloadItem
import butter.droid.base.torrent.Magnet
import butter.droid.base.torrent.StreamInfo
import butter.droid.base.torrent.TorrentHealth
import butter.droid.base.utils.LocaleUtils
import butter.droid.base.utils.LibraryStore
import butter.droid.base.utils.PixelUtils
import butter.droid.base.utils.PrefUtils
import butter.droid.base.utils.ThreadUtils
import butter.droid.fragments.base.BaseDetailFragment
import butter.droid.fragments.dialog.SynopsisDialogFragment
import butter.droid.ui.StreamPicker
import butter.droid.ui.SubtitleSelector
import com.google.android.material.snackbar.Snackbar
import com.squareup.picasso.Picasso
import okhttp3.Call

class MovieDetailFragment : BaseDetailFragment() {
    private var movie: Movie? = null
    private var picker: StreamPicker? = null
    private var subtitle: String? = null
    private var magnet: Magnet? = null
    private var magnetUrl: String? = null
    private var streamCall: Call? = null
    private val youtube = YouTubeManager()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        movie = arguments?.getParcelable(ARG_MOVIE)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        inflater.inflate(R.layout.fragment_moviedetail, container, false).also {
            if (container != null) it.minimumHeight = container.minimumHeight
        }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val current = movie ?: return
        val context = view.context
        butter.droid.ui.StreamingLibraryButton.bind(this, view, current)
        val profile = LibraryStore.activeProfileId(context)
        fun canUseCurrent() = profile == LibraryStore.activeProfileId(context) && LibraryStore.allows(context, current, profile)
        view.findViewById<TextView>(R.id.title).text = current.title
        val rating = view.findViewById<RatingBar>(R.id.rating)
        val score = current.rating?.toDoubleOrNull()?.takeIf { it >= 0 }?.toInt()
        rating.visibility = if (score == null) View.GONE else View.VISIBLE
        if (score != null) {
            rating.progress = score.coerceIn(0, rating.max)
            rating.contentDescription = "Rating: ${rating.progress} out of ${rating.max}"
        }
        view.findViewById<TextView>(R.id.meta).text = buildList {
            current.year?.takeIf(String::isNotBlank)?.let(::add)
            current.runtime?.takeIf(String::isNotBlank)?.let { runtime ->
                add(if (runtime.any(Char::isLetter)) runtime else "$runtime ${getString(R.string.minutes)}")
            }
            current.genre?.takeIf(String::isNotBlank)?.let(::add)
        }.joinToString(" • ")
        val synopsis = view.findViewById<TextView>(R.id.synopsis)
        val more = view.findViewById<Button>(R.id.read_more)
        synopsis.text = current.synopsis
        more.visibility = View.GONE
        if (!current.synopsis.isNullOrEmpty()) synopsis.post {
            val layout = synopsis.layout
            if (layout != null && layout.lineCount > 0 && layout.getEllipsisCount(layout.lineCount - 1) > 0) more.visibility = View.VISIBLE
        }
        more.setOnClickListener {
            if (parentFragmentManager.findFragmentByTag("overlay_fragment") == null) {
                SynopsisDialogFragment().apply { arguments = Bundle().apply { putString("text", current.synopsis) } }
                    .show(parentFragmentManager, "overlay_fragment")
            }
        }
        view.findViewById<View>(R.id.similar_titles).setOnClickListener {
            butter.droid.activities.SearchActivity.startSimilar(requireContext(), current)
        }
        val trailer = view.findViewById<Button>(R.id.watch_trailer)
        trailer.visibility = if (current.trailer.isNullOrEmpty()) View.GONE else View.VISIBLE
        trailer.setOnClickListener {
            if (!canUseCurrent()) return@setOnClickListener
            val url = current.trailer ?: return@setOnClickListener
            if (youtube.isYouTubeUrl(url)) youtube.openVideo(context, url)
            else VideoPlayerActivity.startActivity(requireContext(), StreamInfo(current, null, null, "", null, "", url))
        }
        val play = view.findViewById<Button>(R.id.play_button)
        play.visibility = View.VISIBLE
        val health = view.findViewById<ImageView>(R.id.health)
        val openMagnet = view.findViewById<ImageButton>(R.id.magnet)
        fun streamHealth(torrent: Media.Torrent) =
            if (StreamOptions.isHealthy(torrent)) TorrentHealth.GOOD else TorrentHealth.BAD
        fun select(choice: StreamPicker.Choice?) {
            val torrent = choice?.torrent
            health.visibility = if (torrent == null) View.GONE else View.VISIBLE
            if (torrent != null) {
                health.setImageResource(streamHealth(torrent).getImageResource())
                if (magnetUrl != torrent.url) {
                    magnetUrl = torrent.url
                    magnet = Magnet(context, torrent.url)
                }
            }
            openMagnet.visibility = if (torrent != null && magnet?.canOpen() == true) View.VISIBLE else View.GONE
        }
        health.setOnClickListener {
            val torrent = picker?.current()?.torrent ?: return@setOnClickListener
            val seeds = torrent.seeds ?: 0
            val peers = torrent.peers ?: 0
            val status = streamHealth(torrent)
            Snackbar.make(view, getString(R.string.health_info, getString(status.getStringResource()), seeds, peers), Snackbar.LENGTH_LONG)
                .setAction(R.string.close) { }.show()
        }
        openMagnet.setOnClickListener { if (canUseCurrent()) magnet?.open(requireActivity()) }
        fun info(choice: StreamPicker.Choice) = StreamInfo(
            current, null, choice.torrent.url, choice.torrent.file, subtitle, choice.key
        )
        fun playChoice(choice: StreamPicker.Choice) {
            if (canUseCurrent()) (activity as? FragmentListener)?.playStream(info(choice))
        }
        val streamPicker = StreamPicker(view, ::select, ::playChoice, ::canUseCurrent) { choice ->
            val service = (activity as? MediaDetailActivity)?.getTorrentService()
            if (service == null) Toast.makeText(context, R.string.download_service_unavailable, Toast.LENGTH_SHORT).show()
            else {
                service.enqueueDownload(DownloadItem.fromStreamInfo(info(choice), choice.torrent))
                Toast.makeText(context, R.string.download_queued, Toast.LENGTH_SHORT).show()
            }
        }
        picker = streamPicker
        var loadingStreams = false
        streamPicker.onRequestStreams = {
            if (canUseCurrent() && !loadingStreams) {
                val provider = MobileButterApplication.getAppContext().component.providerManager()
                    .getMediaProvider(ProviderManager.PROVIDER_TYPE_MOVIE) as? MoviesProvider
                if (provider == null) {
                    streamPicker.setLoadError()
                } else {
                    loadingStreams = true
                    streamPicker.setLoading(true)
                    streamCall = provider.getMovieStreams(current, object : MoviesProvider.MovieStreamsCallback {
                        override fun onSuccess(streams: Map<String, Media.Torrent>) = ThreadUtils.runOnUiThread {
                            loadingStreams = false
                            if (this@MovieDetailFragment.view === view && isAdded) {
                                streamCall = null
                                streamPicker.setChoices(streams)
                            }
                        }

                        override fun onFailure(e: Exception) = ThreadUtils.runOnUiThread {
                            loadingStreams = false
                            if (this@MovieDetailFragment.view === view && isAdded) {
                                streamCall = null
                                streamPicker.setLoadError()
                            }
                        }
                    })
                }
            }
        }
        streamPicker.enableStreamingMode()
        streamPicker.restoreResolution(if (savedInstanceState != null) savedInstanceState.getString(STATE_RESOLUTION)
            else arguments?.getString(ARG_RESOLUTION))
        play.setOnClickListener { streamPicker.playOrRequest() }
        val language = PrefUtils.get(context, Prefs.LOCALE, ButterApplication.getSystemLanguage())
        val contentLanguage = LocaleUtils.toLocale(PrefUtils.get(context, Prefs.CONTENT_LOCALE, language)).language
        val choices = current.torrents?.get(contentLanguage)
            ?: current.torrents?.get("en") ?: current.torrents?.values?.firstOrNull()
        choices?.takeIf { it.isNotEmpty() }?.let(streamPicker::setChoices)
            ?: streamPicker.loadAutomatically()
        SubtitleSelector(this, view, MobileButterApplication.getAppContext().component.providerManager()) { subtitle = it }.load(current)
        view.findViewById<ImageView?>(R.id.cover_image)?.let { Picasso.get().load(current.image).fit().centerCrop().into(it) }
        if (arguments?.getBoolean(ARG_PLAY_WHEN_READY) == true && savedInstanceState == null) {
            streamPicker.playOrRequest()
        }
    }

    fun isWaitingForPlay(): Boolean = picker?.isWaitingForPlay() == true
    fun preferredResolution(): String? = picker?.preferredResolution()

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(STATE_RESOLUTION, preferredResolution())
        super.onSaveInstanceState(outState)
    }

    override fun onDestroyView() {
        streamCall?.cancel()
        streamCall = null
        picker = null
        magnet = null
        magnetUrl = null
        subtitle = null
        super.onDestroyView()
    }

    companion object {
        private const val ARG_MOVIE = "movie"
        private const val ARG_PLAY_WHEN_READY = "play_when_ready"
        private const val ARG_RESOLUTION = "resolution"
        private const val STATE_RESOLUTION = "selected_resolution"
        @JvmStatic fun newInstance(movie: Movie, playWhenReady: Boolean = false, resolution: String? = null) = MovieDetailFragment().apply {
            arguments = Bundle().apply {
                putParcelable(ARG_MOVIE, movie)
                putBoolean(ARG_PLAY_WHEN_READY, playWhenReady)
                putString(ARG_RESOLUTION, resolution)
            }
        }
    }
}
