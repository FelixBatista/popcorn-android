/*
 * This file is part of Butter.
 *
 * Butter is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Butter is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with Butter. If not, see <http://www.gnu.org/licenses/>.
 */

package butter.droid.base.fragments;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.github.se_bastiaan.torrentstream.StreamStatus;
import com.github.se_bastiaan.torrentstream.Torrent;
import com.github.se_bastiaan.torrentstreamserver.TorrentServerListener;

import java.util.Map;

import javax.inject.Inject;

import butter.droid.base.R;
import butter.droid.base.activities.TorrentActivity;
import butter.droid.base.content.preferences.Prefs;
import butter.droid.base.manager.provider.ProviderManager;
import butter.droid.base.providers.media.models.Episode;
import butter.droid.base.providers.media.models.Media;
import butter.droid.base.providers.media.models.Movie;
import butter.droid.base.providers.subs.SubsProvider;
import butter.droid.base.subs.SubtitleDownloader;
import butter.droid.base.subs.TimedTextObject;
import butter.droid.base.torrent.StreamInfo;
import butter.droid.base.torrent.TorrentService;
import butter.droid.base.utils.PrefUtils;
import butter.droid.base.utils.ThreadUtils;
import timber.log.Timber;
/**
 * This fragment handles starting a stream of a torrent.
 * <p/>
 * <p/>
 * It does multiple things:
 * <p/>
 * <pre>
 * 1. Downloads torrent file
 * 2. Downloads subtitles file
 * (1 and 2 happen asynchronously. Generally the torrent will take much longer than downloading subs)
 *
 * 3. Starts downloading (buffering) the torrent
 * 4. Starts the Video activity
 * </pre>
 * <p/>
 * <p/>
 * <p/>
 * //todo: most of this logic should probably be factored out into its own service at some point
 */
public abstract class BaseStreamLoadingFragment extends Fragment
        implements TorrentServerListener,
        SubtitleDownloader.ISubtitleDownloaderListener,
        SubsProvider.Callback {

    @Inject
    ProviderManager providerManager;

    protected FragmentListener mCallback;
    protected boolean mPlayingExternal = false;
    protected Boolean mPlayerStarted = false;
    private final PlaybackStartGate mPlaybackStart = new PlaybackStartGate();
    private TorrentService mService;

    protected StreamInfo mStreamInfo;
    private State mState;

    public enum State {
        UNINITIALISED, WAITING_TORRENT, WAITING_SUBTITLES, BUFFERING, STREAMING, ERROR
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setRetainInstance(true);
    }

    @Override
    public void onActivityCreated(@Nullable Bundle savedInstanceState) {
        super.onActivityCreated(savedInstanceState);

        ThreadUtils.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                mStreamInfo = mCallback.getStreamInformation();
                if (mStreamInfo == null) {
                    getActivity().finish();
                    return;
                }
                loadSubtitles();
            }
        });

        if (!(getActivity() instanceof TorrentActivity)) {
            throw new IllegalStateException("Parent activity is not a TorrentBaseActivity");
        }
    }

    @Override
    public void onAttach(Context context) {
        super.onAttach(context);
        if (context instanceof FragmentListener) mCallback = (FragmentListener) context;
    }

    public void onTorrentServiceConnected() {
        if(getActivity() == null)
            return;

        mService = ((TorrentActivity)getActivity()).getTorrentService();
        if(mService != null) {
            mService.addListener(this);
            startStream();
        }
    }

    public void onTorrentServiceDisconnected() {
        if(mService != null) {
            mService.removeListener(this);
        }
    }

    /** Make the background torrent notification reopen the selected player. */
    protected void setExternalPlayerIntent(Intent intent) {
        if (mService != null) {
            mService.setExternalPlayerIntent(intent);
        }
    }

    @Override
    public void onPause() {
        super.onPause();
        if (null != mService) {
            mService.removeListener(this);
        }
    }

    /**
     * Update the view based on a state.
     *
     * @param state View state
     * @param extra - an optional extra piece of data relating to the state, such as an error message, or status data
     */
    protected abstract void updateView(State state, Object extra);

    /**
     * Start the internal player for a streaming torrent
     *
     * @param location Location
     * @param resumePosition Resume position
     */
    protected abstract void startPlayerActivity(String location, int resumePosition);
    protected void setState(final State state) {
        setState(state, null);
    }
    private void setState(final State state, final Object extra) {
        mState = state;

        ThreadUtils.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                updateView(state, extra);
            }
        });
    }

    /**
     * Starts the player for a torrent stream.
     * <p/>
     * Will either start an external player, or the internal one
     */
    private void startPlayer() {
        String location = mPlaybackStart.getLocation();
        if (mPlayerStarted || mService == null || !isAdded() || location == null) {
            return;
        }
        if (mPlaybackStart.getReadyLocation() == null) {
            ThreadUtils.runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    setState(State.WAITING_SUBTITLES);
                }
            });
            return;
        }

        if (!mPlayerStarted) {
            Timber.d("Starting video player");
            mService.removeListener(BaseStreamLoadingFragment.this);
            startPlayerActivity(location, 0);

            mPlayerStarted = true;
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        if (mPlayerStarted) {
            if(!mPlayingExternal)
                getActivity().onBackPressed();
        }

        if(mService != null && mService.isStreaming() && mService.isReady()) {
            onStreamReady(mService.getCurrentTorrent());
            onServerReady(mService.getCurrentStreamUrl());
        }

        if(mState == null) {
            setState(State.WAITING_TORRENT);
        } else {
            setState(mState);
        }
    }

    /**
     * Starts the torrent service streaming a torrent url
     */
    private void startStream() {
        if (null == mService) throw new IllegalStateException("Torrent service must be bound");
        String torrentUrl = mStreamInfo.getTorrentUrl();
        String torrentFile = mStreamInfo.getTorrentFile();

        //if the torrent service is currently streaming another file, stop it.
        if (mService.isStreaming() && !android.text.TextUtils.equals(mService.getCurrentTorrentUrl(), torrentUrl)) {
            mService.stopStreaming();
        } else if(mService.isReady()) {
            onStreamReady(mService.getCurrentTorrent());
            onServerReady(mService.getCurrentStreamUrl());
        }

        //start streaming the new file
        mService.streamTorrent(torrentUrl, torrentFile);
    }

    /**
     * Stops the torrent service streaming
     */
    public void cancelStream() {
        if (mService != null) {
            mService.stopStreaming();
        }
    }

    @Override
    public void onStreamStarted(Torrent torrent) {
        setState(State.BUFFERING);
    }

    @Override
    public void onStreamError(Torrent torrent, final Exception e) {
        if (!isAdded() || getActivity() == null || getActivity().isFinishing()) return;
        String message = e == null ? "" : e.getMessage();
        if ("Write error".equals(message)) {
            setState(State.ERROR, getString(R.string.error_files));
        } else if ("Torrent error".equals(message)) {
            setState(State.ERROR, getString(R.string.torrent_failed));
        } else {
            setState(State.ERROR, getString(R.string.unknown_error));
        }
    }

    /**
     * Called when torrent buffering has reached 100%
     *
     * @param torrent The torrent file
     */
    @Override
    public void onStreamReady(Torrent torrent) { }

    /**
     * Called when the torrent server is running
     * @param url
     */
    @Override
    public void onServerReady(String url) {
        if (android.text.TextUtils.isEmpty(url)) {
            setState(State.ERROR, getString(R.string.unknown_error));
            return;
        }
        Timber.d("Stream server ready");
        mPlaybackStart.serverReady(url);
        startPlayer();
    }

    /**
     * Called when the torrent buffering status has been updated
     *
     * @param torrent The torrent
     * @param status Stream status
     */
    @Override
    public void onStreamProgress(Torrent torrent, StreamStatus status) {
        if (mPlayerStarted) return;
        if (mPlaybackStart.getLocation() != null) {
            startPlayer();
            return;
        }
        setState(State.STREAMING, status);
    }

    @Override
    public void onStreamPrepared(Torrent torrent) { }

    @Override
    public void onStreamStopped() {

    }

    /**
     * Downloads the subs file
     */
    private void loadSubtitles() {
        Media media = mStreamInfo.getMedia();
        if (media == null) return;

        SubsProvider subsProvider = providerManager.getCurrentSubsProvider();
        if (subsProvider == null) return;

        if (mStreamInfo.isShow()) {
            subsProvider.getList((Episode) media, this);
        }
        else {
            subsProvider.getList((Movie) media, this);
        }
    }

    @Override
    public void onSuccess(Map<String, String> items) {
        ThreadUtils.runOnUiThread(() -> handleSubtitlesFound(items));
    }

    private void handleSubtitlesFound(Map<String, String> items) {
        if (!isAdded() || getActivity() == null || mStreamInfo == null || mPlayerStarted) return;
        Media media = mStreamInfo.getMedia();
        if (media == null) return;
        media.subtitles = items;

        mPlaybackStart.subtitlesFinished();

        if (media.subtitles == null || media.subtitles.size() == 0) {
            startPlayer();
            return;
        }

        if (mStreamInfo.getSubtitleLanguage() == null) {
            String defaultSubtitle = PrefUtils.get(getActivity(), Prefs.SUBTITLE_DEFAULT, "en");
            if (media.subtitles.containsKey(defaultSubtitle)) {
                mStreamInfo.setSubtitleLanguage(defaultSubtitle);
            } else if (media.subtitles.containsKey("en")) {
                mStreamInfo.setSubtitleLanguage("en");
            } else {
                mStreamInfo.setSubtitleLanguage(SubsProvider.SUBTITLE_LANGUAGE_NONE);
            }
        }

        if (mStreamInfo.getSubtitleLanguage() != null && !mStreamInfo.getSubtitleLanguage().equals(SubsProvider.SUBTITLE_LANGUAGE_NONE)) {
            String mSubtitleLanguage = mStreamInfo.getSubtitleLanguage();
            mPlaybackStart.subtitlesStarted();
            SubsProvider provider = providerManager.getCurrentSubsProvider();
            if (provider == null || !provider.isAvailable()) {
                mPlaybackStart.subtitlesFinished();
                mStreamInfo.setSubtitleLanguage(SubsProvider.SUBTITLE_LANGUAGE_NONE);
                startPlayer();
                return;
            }
            SubtitleDownloader subtitleDownloader = new SubtitleDownloader(provider,
                    getActivity(), mStreamInfo, mSubtitleLanguage);
            subtitleDownloader.setSubtitleDownloaderListener(this);
            subtitleDownloader.downloadSubtitle();
        } else {
            startPlayer();
        }
    }

    @Override
    public void onFailure(Exception e) {
        ThreadUtils.runOnUiThread(() -> finishSubtitlePreparation(false));
    }

    @Override
    public void onSubtitleDownloadCompleted(boolean isSuccessful, TimedTextObject subtitleFile) {
        ThreadUtils.runOnUiThread(() -> finishSubtitlePreparation(isSuccessful));
    }

    private void finishSubtitlePreparation(boolean successful) {
        mPlaybackStart.subtitlesFinished();
        if (!successful && mStreamInfo != null) {
            mStreamInfo.setSubtitleLanguage(SubsProvider.SUBTITLE_LANGUAGE_NONE);
        }
        startPlayer();
    }

    public interface FragmentListener {
        StreamInfo getStreamInformation();
    }

}
