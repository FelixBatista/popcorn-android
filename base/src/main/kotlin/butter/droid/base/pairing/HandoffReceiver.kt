// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.pairing

import android.app.AlertDialog
import android.content.Context
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.providers.media.CinemetaProvider
import butter.droid.base.providers.media.TorrentioProvider
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.providers.media.models.Show
import butter.droid.base.torrent.StreamInfo
import butter.droid.base.utils.LibraryStore
import butter.droid.base.utils.NetworkUtils
import butter.droid.base.utils.PrefUtils
import butter.droid.base.vlc.RemotePlaybackBridge
import com.fasterxml.jackson.databind.ObjectMapper
import okhttp3.OkHttpClient
import org.json.JSONObject
import org.popcorntime.shared.LibraryKind
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Resolves the media on the receiving device and acknowledges a confirmed playback session. */
internal object HandoffReceiver {
    private val http = OkHttpClient.Builder().callTimeout(25, TimeUnit.SECONDS).build()
    private val busy = AtomicBoolean()

    fun receive(context: Context, peer: PairedDevices.Device, request: JSONObject): JSONObject {
        val profile = peer.profileId
        val key = request.optJSONObject("key")?.let(PairingOperations::decodeKey)
            ?: return PairingRuntime.failure("Mídia inválida")
        if (!PairingOperations.shareable(key) || key.kind == LibraryKind.SERIES)
            return PairingRuntime.failure("Mídia indisponível")
        val edition = request.optString("edition")
        val position = request.optLong("position", -1)
        if (!PairingEdition.valid(edition) || position < 0 || !PairingOperations.authorized(context, peer) ||
            !networkAllowed(context) || !busy.compareAndSet(false, true))
            return PairingRuntime.failure("Transferência indisponível nesta rede")
        try {
            val accepted = AtomicBoolean()
            val answer = CountDownLatch(1)
            PairingOperations.onMain {
                val activity = PairingRuntime.currentActivity()
                if (activity == null) answer.countDown()
                else AlertDialog.Builder(activity).setTitle("Receber reprodução")
                    .setMessage("Abrir neste dispositivo a reprodução enviada pelo dispositivo pareado?")
                    .setNegativeButton("Cancelar") { _, _ -> answer.countDown() }
                    .setPositiveButton("Receber") { _, _ -> accepted.set(true); answer.countDown() }
                    .setOnCancelListener { answer.countDown() }.show()
            }
            if (!answer.await(60, TimeUnit.SECONDS) || !accepted.get()) return PairingRuntime.failure("Transferência cancelada")
            if (!PairingOperations.authorized(context, peer) || !networkAllowed(context))
                return PairingRuntime.failure("A autorização ou a rede mudou")
            val catalog = CinemetaProvider(context, http, ObjectMapper())
            val mediaResult = AtomicReference<List<Media>>()
            val metadata = CountDownLatch(1)
            val callback = object : CinemetaProvider.Callback {
                override fun onSuccess(items: ArrayList<Media>) { mediaResult.set(items); metadata.countDown() }
                override fun onFailure(e: Exception) { metadata.countDown() }
            }
            if (key.kind == LibraryKind.MOVIE) catalog.getMovie(key.titleId, callback)
            else catalog.getShow(key.titleId, callback)
            if (!metadata.await(28, TimeUnit.SECONDS)) { catalog.cancel(); return PairingRuntime.failure("Catálogo indisponível") }
            val media = mediaResult.get()?.firstOrNull() ?: return PairingRuntime.failure("Título indisponível")
            if (!LibraryStore.allows(context, media, profile)) return PairingRuntime.failure("Título restrito para este perfil")
            val show = media as? Show
            val episode = if (key.kind == LibraryKind.EPISODE) {
                show?.episodes?.firstOrNull { it.videoId == key.episodeId }
                    ?: return PairingRuntime.failure("Episódio indisponível")
            } else null
            val streams = TorrentioProvider(context, http, ObjectMapper())
            val sources = AtomicReference<List<TorrentioProvider.Stream>>()
            val resolved = CountDownLatch(1)
            val sourceCallback = object : TorrentioProvider.Callback {
                override fun onSuccess(streams: List<TorrentioProvider.Stream>) { sources.set(streams); resolved.countDown() }
                override fun onFailure(e: Exception) { resolved.countDown() }
            }
            if (episode == null) streams.getMovieStreams(key.titleId, sourceCallback)
            else streams.getEpisodeStreams(key.titleId, episode.season, episode.episode, sourceCallback)
            if (!resolved.await(28, TimeUnit.SECONDS)) { streams.cancel(); return PairingRuntime.failure("Fontes indisponíveis") }
            val options = sources.get().orEmpty()
            val source = options.firstOrNull { PairingEdition.from(it.torrent.url, it.torrent.file) == edition }
                ?: return PairingRuntime.failure("A mesma edição não está disponível")
            val torrent = source.torrent
            val info = if (episode != null) StreamInfo(episode, show, torrent.url, torrent.file, null, source.quality)
                else StreamInfo(media as? Movie ?: return PairingRuntime.failure("Título inválido"), null,
                    torrent.url, torrent.file, null, source.quality)
            if (LibraryStore.key(info) != key) return PairingRuntime.failure("Identidade da mídia divergente")
            val previousSession = RemotePlaybackBridge.snapshot()?.sessionId
            val launched = PairingOperations.onMain {
                val activity = PairingRuntime.currentActivity()
                val launcher = PairingRuntime.launcher
                if (activity == null || launcher == null || !PairingOperations.authorized(context, peer) ||
                    !networkAllowed(context)) false
                else { launcher(activity, info, show, position, true); true }
            }
            if (!launched) return PairingRuntime.failure("Não foi possível abrir a reprodução")
            val deadline = android.os.SystemClock.elapsedRealtime() + 75_000
            while (android.os.SystemClock.elapsedRealtime() < deadline) {
                if (!PairingOperations.authorized(context, peer) || !networkAllowed(context))
                    return PairingRuntime.failure("A autorização ou a rede mudou")
                val state = RemotePlaybackBridge.snapshot()
                if (state?.profileId == profile && state.sessionId != previousSession && state.mediaKey == key &&
                    state.editionId == edition && state.ready && !state.playing) {
                    return PairingWire.message("ok").put("session", state.sessionId).put("position", state.positionMs)
                }
                Thread.sleep(250)
            }
            return PairingRuntime.failure("A reprodução não ficou pronta")
        } finally {
            busy.set(false)
        }
    }

    private fun networkAllowed(context: Context): Boolean = NetworkUtils.isNetworkConnected(context) &&
        (!PrefUtils.get(context, Prefs.WIFI_ONLY, true) || NetworkUtils.isWifiConnected(context) ||
            NetworkUtils.isEthernetConnected(context))
}
