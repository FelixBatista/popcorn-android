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
import android.content.DialogInterface;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import com.connectsdk.device.ConnectableDevice;
import com.github.se_bastiaan.torrentstream.StreamStatus;
import com.github.se_bastiaan.torrentstream.Torrent;
import com.github.se_bastiaan.torrentstreamserver.TorrentServerListener;
import com.google.android.material.snackbar.Snackbar;

import org.videolan.libvlc.interfaces.IVLCVout;
import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.MediaPlayer;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.inject.Inject;

import butter.droid.base.ButterApplication;
import butter.droid.base.R;
import butter.droid.base.beaming.BeamDeviceListener;
import butter.droid.base.beaming.BeamManager;
import butter.droid.base.content.preferences.Prefs;
import butter.droid.base.fragments.dialog.FileSelectorDialogFragment;
import butter.droid.base.fragments.dialog.NumberPickerDialogFragment;
import butter.droid.base.fragments.dialog.StringArraySelectorDialogFragment;
import butter.droid.base.manager.provider.ProviderManager;
import butter.droid.base.providers.media.models.Media;
import butter.droid.base.providers.subs.SubsProvider;
import butter.droid.base.subs.Caption;
import butter.droid.base.subs.SubtitleDownloader;
import butter.droid.base.subs.TimedTextObject;
import butter.droid.base.torrent.StreamInfo;
import butter.droid.base.torrent.TorrentService;
import butter.droid.base.utils.FragmentUtil;
import butter.droid.base.vlc.PlaybackMediaPlayer;
import butter.droid.base.utils.LocaleUtils;
import butter.droid.base.utils.PlaybackResumeStore;
import butter.droid.base.utils.PrefUtils;
import butter.droid.base.vlc.VLCInstance;
import butter.droid.base.vlc.VLCOptions;
import timber.log.Timber;

public abstract class BaseVideoPlayerFragment
    extends Fragment
    implements IVLCVout.Callback,
        IVLCVout.OnNewVideoLayoutListener,
        TorrentServerListener,
        MediaPlayer.EventListener,
        SubtitleDownloader.ISubtitleDownloaderListener {

    @Inject
    ProviderManager providerManager;

    public static final String RESUME_POSITION = "resume_position";
    private static final int SUBTITLE_MINIMUM_SIZE = 10;
    private static final ExecutorService PLAYBACK_STORAGE = Executors.newSingleThreadExecutor();
    private boolean mResumeCleared;

    private LibVLC mLibVLC;
    private MediaPlayer mMediaPlayer;
    private android.os.ParcelFileDescriptor mContentDescriptor;
    private SurfaceView mAttachedVideoSurface;
    private Long mResumePosition = 1L;
    private long mDuration = 0L;

    private static final int SURFACE_BEST_FIT = 0;
    private static final int SURFACE_FIT_HORIZONTAL = 1;
    private static final int SURFACE_FIT_VERTICAL = 2;
    private static final int SURFACE_FILL = 3;
    private static final int SURFACE_16_9 = 4;
    private static final int SURFACE_4_3 = 5;
    private static final int SURFACE_ORIGINAL = 6;

    protected Media mMedia;
    protected boolean mShowReload = false;

    private int mCurrentSize = SURFACE_BEST_FIT;
    private long mBufferedBytes;
    private long mBufferedFileSize;
    private boolean mFullMediaAvailable = false;

    private String mCurrentSubsLang = SubsProvider.SUBTITLE_LANGUAGE_NONE;
    private TimedTextObject mSubs;
    private Caption mLastSub = null;
    private File mSubsFile = null;

    private boolean mEnded = false;
    private boolean mSeeking = false;
    private boolean mMediaReady = false;
    private boolean mMediaLoaded = false;
    private long mPublishedSecond = -1;
    private long mPublishedDuration = -1;
    private long mLastDurationCheck = -1;
    private boolean mSubtitleRefreshNeeded = true;
    private final Handler mPlaybackHandler = new Handler(Looper.getMainLooper());
    private final Runnable mPlaybackUpdate = new Runnable() {
        @Override public void run() {
            if (mVlcReleased || mMediaPlayer == null || !isResumed()) return;
            if (mMediaLoaded) {
                try {
                    long now = SystemClock.elapsedRealtime();
                    if (mDuration <= 0 || mLastDurationCheck < 0 || now - mLastDurationCheck >= 5000) {
                        long duration = mMediaPlayer.getLength();
                        if (duration > 0) mDuration = duration;
                        mLastDurationCheck = now;
                    }
                    if (isPlaying() && !mPlaybackActive) {
                        mPlaybackActive = true;
                        updatePlayPauseState();
                    }
                    resumeVideo();
                    long position = getCurrentTime();
                    long second = position / 1000;
                    if (second != mPublishedSecond || mDuration != mPublishedDuration) {
                        mPublishedSecond = second;
                        mPublishedDuration = mDuration;
                        onProgressChanged(position, mDuration);
                        persistPlaybackPosition(false, position, mDuration);
                    }
                    if (mSubs != null && mPlaybackActive) progressSubtitleCaption(position);
                } catch (IllegalStateException ignored) {
                    // The native player can be released during a surface transition.
                }
            }
            mPlaybackHandler.postDelayed(this, mSubs == null ? 1000 : 500);
        }
    };
    private boolean mVlcReleased = false;
    private boolean mAudioTrackConfigured = false;
    private int mUserSelectedAudioTrack = Integer.MIN_VALUE;
    private boolean mResumeApplied = false;
    private boolean mPlaybackActive = false;
    private long mPendingRouteResumePosition = -1L;
    private boolean mPendingRoutePauseAfterSeek;
    private Runnable mPendingRouteReady;
    private TorrentService mTorrentService;
    private long mLastResumeSavePosition = -1L;
    private long mLastResumeSaveTime = 0L;

    private int mVideoHeight;
    private int mVideoWidth;
    private int mVideoVisibleHeight;
    private int mVideoVisibleWidth;
    private int mSarNum;
    private int mSarDen;
    private int mSubtitleOffset = 0;

    // probably required when hardware acceleration selection during playback is implemented
    @SuppressWarnings("FieldCanBeLocal")
    private boolean mDisabledHardwareAcceleration = false;

    protected Callback mCallback;

    private View mRootView;

    private static LibVLC LibVLC() {
        return VLCInstance.get(ButterApplication.getAppContext());
    }

    @Override
    public void onAttach(Context context) {
        super.onAttach(context);
        if (context instanceof Callback) mCallback = (Callback) context;
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setRetainInstance(true);
        setHasOptionsMenu(true);
    }

    @Nullable
    @Override
    public View onCreateView(LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        return super.onCreateView(inflater, container, savedInstanceState);
    }

    @Override
    public void onViewCreated(View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        mRootView = view;
    }

    @Override
    public void onActivityCreated(@Nullable Bundle savedInstanceState) {
        super.onActivityCreated(savedInstanceState);

        if (getActivity() instanceof Callback && mCallback == null) {
            mCallback = (Callback) getActivity();
        }

        mVlcReleased = false;
        mMediaLoaded = false;
        mResumeCleared = false;
        mDuration = 0L;
        mBufferedBytes = 0;
        mBufferedFileSize = 0;
        mPublishedSecond = -1;
        mPublishedDuration = -1;
        mLastDurationCheck = -1;
        mResumeApplied = false;
        mLastResumeSavePosition = -1L;
        mLastResumeSaveTime = 0L;
        mResumePosition = mCallback.getResumePosition();
        PrefUtils.save(getActivity(), RESUME_POSITION, mResumePosition);

        if (!VLCInstance.hasCompatibleCPU(getContext())) {
            getActivity().finish();
            return;
        }

        StreamInfo streamInfo = mCallback.getInfo();

        if (streamInfo == null){
            getActivity().finish();
            return;
        }

        mMedia = streamInfo.getMedia();
        String location = streamInfo.getVideoLocation();
        mFullMediaAvailable = !TextUtils.isEmpty(location)
                && (location.startsWith("file://") || location.startsWith("/"));

        mLibVLC = LibVLC();

        mMediaPlayer = new PlaybackMediaPlayer(mLibVLC);
        mMediaPlayer.setEventListener(this);

        mTorrentService = mCallback.getService();
        if (mTorrentService != null) {
            mTorrentService.addListener(this);
        }

        setProgressVisible(true);

        if (null == streamInfo.getSubtitleLanguage()) {
            // Get selected default subtitle
            String defaultSubtitle = PrefUtils.get(
                    getActivity(),
                    Prefs.SUBTITLE_DEFAULT,
                    SubsProvider.SUBTITLE_LANGUAGE_NONE);
            streamInfo.setSubtitleLanguage(defaultSubtitle);
            mCurrentSubsLang = defaultSubtitle;
            Timber.d("Using default subtitle: " + mCurrentSubsLang);
        }

        if (mMedia == null || (!providerManager.hasCurrentSubsProvider()
                && (mMedia.subtitles == null || mMedia.subtitles.isEmpty()))) {
            streamInfo.setSubtitleLanguage(SubsProvider.SUBTITLE_LANGUAGE_NONE);
            mCurrentSubsLang = SubsProvider.SUBTITLE_LANGUAGE_NONE;
        }

        if (!streamInfo.getSubtitleLanguage().equals(SubsProvider.SUBTITLE_LANGUAGE_NONE)) {
            Timber.d("Download default subtitle");
            mCurrentSubsLang = streamInfo.getSubtitleLanguage();
            loadOrDownloadSubtitle();
        }

        int subtitleSize = PrefUtils.get(getActivity(), Prefs.SUBTITLE_SIZE,
                getResources().getInteger(R.integer.player_subtitles_default_text_size));
        if (PrefUtils.get(getActivity(), Prefs.SUBTITLE_SIZE_AUTO, false)) {
            subtitleSize = -1;
        }
        updateSubtitleSize(subtitleSize);

        prepareVlcVout();
        if(mMediaReady)
            loadMedia();
    }

    @Override
    public void onResume() {
        super.onResume();

        if (shouldAttachVideoSurfaceOnResume()) {
            prepareVlcVout();
        }
        BeamManager.getInstance(getActivity()).addDeviceListener(mDeviceListener);
        mPlaybackHandler.removeCallbacks(mPlaybackUpdate);
        mPlaybackHandler.post(mPlaybackUpdate);
    }

    @Override
    public void onPause() {
        mPlaybackHandler.removeCallbacks(mPlaybackUpdate);
        super.onPause();

        // Keep the embedded player alive when Android sends the activity to
        // the background (for example, when Home is pressed). The foreground
        // TorrentService keeps the process important; onResume rebinds the
        // primary surface if Android recreated it.
        if (mMediaPlayer != null && !mVlcReleased) {
            saveVideoCurrentTime();
        }

        BeamManager.getInstance(getActivity()).removeDeviceListener(mDeviceListener);
    }

    @Override
    public void onDestroy() {
        mPlaybackHandler.removeCallbacks(mPlaybackUpdate);
        if (mMediaPlayer != null && !mVlcReleased) {
            saveVideoCurrentTime();
        }
        super.onDestroy();

        PrefUtils.save(getActivity(), RESUME_POSITION, 0);
        mVlcReleased = true;

        if (mMediaPlayer != null) {
            mMediaPlayer.setEventListener(null);
            mMediaPlayer.release();
        }
        closeContentDescriptor();
        if (mLibVLC != null) {
            mLibVLC.release();
        }

        if (mTorrentService != null) {
            mTorrentService.removeListener(this);
            mTorrentService = null;
        }
    }

    public void onMediaReady() {
        if(!mMediaReady) {
            mMediaReady = true;
        }
        if(mLibVLC != null && !mMediaLoaded) {
            loadMedia();
        }
    }

    protected void disableHardwareAcceleration() {
        mDisabledHardwareAcceleration = true;
        saveVideoCurrentTime();
    }

    /**
     * External extras: - position (long) - position of the video to start with (in ms)
     */
    @SuppressWarnings({"unchecked"})
    protected void loadMedia() {
        StreamInfo streamInfo = mCallback.getInfo();
        if (!setMediaForOutputRoute(streamInfo == null ? null : streamInfo.getVideoLocation(),
                shouldUseNoDirectRender())) {
            return;
        }

        mMediaLoaded = true;
        long resumeFrom = PrefUtils.get(getActivity(), RESUME_POSITION, mResumePosition);
        if (resumeFrom > 0) {
            mMediaPlayer.setTime(resumeFrom);
        }
        long duration = mMediaPlayer.getLength();
        if (duration > 0) mDuration = duration;
        mMediaPlayer.play();
        mEnded = false;
    }

    /** True only when LibVLC is currently attached to a Presentation surface. */
    protected boolean shouldUseNoDirectRender() {
        SurfaceView primarySurface = getVideoSurface();
        return mAttachedVideoSurface != null && mAttachedVideoSurface != primarySurface;
    }

    private boolean setMediaForOutputRoute(String location, boolean externalOutput) {
        if (mMediaPlayer == null || mLibVLC == null || TextUtils.isEmpty(location)) {
            if (getActivity() != null) {
                Toast.makeText(getActivity(), "Error loading media", Toast.LENGTH_LONG).show();
                getActivity().finish();
            }
            return false;
        }
        String videoLocation = location;
        if (Uri.parse(videoLocation).getScheme() == null) {
            videoLocation = "file://" + videoLocation;
        }
        int flags = (mDisabledHardwareAcceleration ? VLCOptions.MEDIA_NO_HWACCEL : 0)
                | VLCOptions.MEDIA_VIDEO;
        if (externalOutput) {
            flags |= VLCOptions.MEDIA_NO_DIRECT_RENDER;
        }
        Uri uri = Uri.parse(videoLocation);
        org.videolan.libvlc.Media media;
        if ("content".equalsIgnoreCase(uri.getScheme())) {
            closeContentDescriptor();
            try {
                mContentDescriptor = getActivity().getContentResolver().openFileDescriptor(uri, "r");
                if (mContentDescriptor == null) return false;
                media = new org.videolan.libvlc.Media(mLibVLC, mContentDescriptor.getFileDescriptor());
            } catch (java.io.IOException | SecurityException e) {
                Timber.e(e, "Unable to open content URI");
                return false;
            }
        } else {
            media = new org.videolan.libvlc.Media(mLibVLC, uri);
        }
        VLCOptions.setMediaOptions(media, getActivity(), flags);
        mAudioTrackConfigured = false;
        mMediaPlayer.setMedia(media);
        media.release();
        return true;
    }

    private void closeContentDescriptor() {
        if (mContentDescriptor != null) {
            try {
                mContentDescriptor.close();
            } catch (java.io.IOException e) {
                Timber.w(e, "Unable to close content descriptor");
            }
            mContentDescriptor = null;
        }
    }

    /**
     * Reopen the current media after an output-route change. LibVLC applies
     * MediaCodec direct-render options at media creation, so merely swapping a
     * SurfaceView is not enough when HDMI appears or disappears.
     */
    protected void reloadMediaForOutputRoute(long preservePosition, boolean resumePlayback,
                                             boolean externalOutput, Runnable onReady) {
        StreamInfo streamInfo = mCallback == null ? null : mCallback.getInfo();
        if (!setMediaForOutputRoute(streamInfo == null ? null : streamInfo.getVideoLocation(),
                externalOutput)) {
            if (onReady != null) {
                onReady.run();
            }
            return;
        }
        mResumeApplied = true;
        mPendingRouteResumePosition = Math.max(0L, preservePosition);
        mPendingRoutePauseAfterSeek = !resumePlayback;
        mPendingRouteReady = onReady;
        mEnded = false;
        // Opening is required for LibVLC to create a new decoder/vout. A
        // paused handoff pauses again in the Playing event after its position
        // has been restored.
        mMediaPlayer.play();
    }

    private void applyPendingRouteResume() {
        if (mPendingRouteResumePosition < 0L) {
            return;
        }
        long position = mPendingRouteResumePosition;
        boolean pauseAfterSeek = mPendingRoutePauseAfterSeek;
        Runnable ready = mPendingRouteReady;
        mPendingRouteResumePosition = -1L;
        mPendingRouteReady = null;
        mPendingRoutePauseAfterSeek = false;
        if (position > 0L) {
            try {
                mMediaPlayer.setTime(position);
            } catch (IllegalStateException ignored) {
                // Surface teardown won the race; the next route attach will retry.
            }
        }
        if (pauseAfterSeek) {
            mMediaPlayer.pause();
        }
        if (ready != null) {
            ready.run();
        }
    }

    protected abstract void setProgressVisible(boolean visible);

    protected abstract void showOverlay();

    protected abstract void showPlayerInfo(String info);

    protected abstract void onProgressChanged(long currentTime, long duration);

    protected abstract void updatePlayPauseState();

    protected abstract void onErrorEncountered();

    protected abstract void onHardwareAccelerationError();

    /**
     * Secondary-display players can own the LibVLC output while the activity
     * remains resumed. Do not steal that output back for the primary surface.
     */
    protected boolean shouldAttachVideoSurfaceOnResume() {
        return true;
    }

    protected abstract void showTimedCaptionText(Caption text);

    protected abstract SurfaceView getVideoSurface();

    protected void setSeeking(boolean seeking) {
        mSeeking = seeking;
    }

    protected boolean isSeeking() {
        return mSeeking;
    }

    private void prepareVlcVout() {
        attachVideoSurface(getVideoSurface());
    }

    /** Attach LibVLC to a surface, including a surface owned by an external-display Presentation. */
    protected void attachVideoSurface(final SurfaceView surface) {
        attachVideoSurface(surface, getCurrentTime());
    }

    /** Attach a new output surface without losing the current playback position. */
    protected void attachVideoSurface(final SurfaceView surface, final long preservePosition) {
        attachVideoSurface(surface, preservePosition, false);
    }

    /** Attach a surface and optionally resume playback after the surface is ready. */
    protected void attachVideoSurface(final SurfaceView surface, final long preservePosition,
                                      final boolean resumeAfterAttach) {
        attachVideoSurface(surface, preservePosition, resumeAfterAttach, null);
    }

    /** Attach a surface and notify once its first layout/restore pass is complete. */
    protected void attachVideoSurface(final SurfaceView surface, final long preservePosition,
                                      final boolean resumeAfterAttach, final Runnable onReady) {
        if (mMediaPlayer == null || mVlcReleased || surface == null) {
            if (onReady != null) {
                onReady.run();
            }
            return;
        }
        final IVLCVout vlcVout = mMediaPlayer.getVLCVout();
        if (vlcVout.areViewsAttached()) {
            vlcVout.detachViews();
        }
        vlcVout.removeCallback(this);
        vlcVout.setVideoView(surface);
        vlcVout.addCallback(this);
        vlcVout.attachViews(this);
        mAttachedVideoSurface = surface;

        // A Presentation surface may finish layout after attachViews(). Reapply
        // the native output geometry once Android has assigned its real size.
        surface.post(new Runnable() {
            @Override
            public void run() {
                if (mAttachedVideoSurface == surface && mMediaPlayer != null && !mVlcReleased) {
                    try {
                        changeSurfaceSize(false);
                        long target = 0;
                        if (preservePosition > 0) {
                            long duration = mMediaPlayer.getLength();
                            target = duration > 0 ? Math.min(preservePosition, duration) : preservePosition;
                        }
                        if (resumeAfterAttach) {
                            mMediaPlayer.play();
                            if (target > 0) {
                                // A stopped Media accepts the seek reliably
                                // after play has reopened the stream.
                                mMediaPlayer.setTime(target);
                            }
                        } else if (target > 0) {
                            mMediaPlayer.setTime(target);
                        }
                        if (onReady != null) {
                            onReady.run();
                        }
                    } catch (IllegalStateException ignored) {
                        // LibVLC may finish releasing while Android is tearing
                        // down a Presentation surface. Release the controller
                        // transition lock instead of leaving display switching
                        // permanently disabled.
                        if (onReady != null) {
                            onReady.run();
                        }
                    }
                }
            }
        });
    }

    protected void detachVideoSurface() {
        if (mMediaPlayer == null) {
            return;
        }
        final IVLCVout vlcVout = mMediaPlayer.getVLCVout();
        if (vlcVout.areViewsAttached()) {
            vlcVout.detachViews();
        }
        vlcVout.removeCallback(this);
        mAttachedVideoSurface = null;
    }

    /** Paint a detached SurfaceView black so its previous buffer is not retained. */
    protected void clearVideoSurface(SurfaceView surface) {
        if (surface == null || !surface.getHolder().getSurface().isValid()) {
            return;
        }
        Canvas canvas = null;
        try {
            SurfaceHolder holder = surface.getHolder();
            canvas = holder.lockCanvas();
            if (canvas != null) {
                canvas.drawColor(Color.BLACK);
            }
        } catch (IllegalArgumentException ignored) {
            // The display can disappear between validity and lockCanvas().
        } finally {
            if (canvas != null) {
                try {
                    surface.getHolder().unlockCanvasAndPost(canvas);
                } catch (IllegalArgumentException ignored) {
                    // Surface teardown won the race.
                }
            }
        }
    }

    private SurfaceView getAttachedVideoSurface() {
        return mAttachedVideoSurface == null ? getVideoSurface() : mAttachedVideoSurface;
    }

    /** Height of the display currently receiving LibVLC video output. */
    protected int getActiveVideoDisplayHeight() {
        SurfaceView activeSurface = getAttachedVideoSurface();
        int height = activeSurface == null ? 0 : activeSurface.getHeight();
        if (height <= 1) {
            height = getResources().getDisplayMetrics().heightPixels;
        }
        return height;
    }

    private void saveVideoCurrentTime() {
        if (mMediaPlayer == null || mVlcReleased || getActivity() == null) {
            return;
        }
        try {
            long currentTime = mMediaPlayer.getTime();
            PrefUtils.save(getActivity(), RESUME_POSITION, currentTime);
            persistPlaybackPosition(true);
        } catch (IllegalStateException ignored) {
            // LibVLC may already be tearing down while the activity exits.
        }
    }

    /** Save a position often enough to survive Home, process death, or a link transition. */
    private void persistPlaybackPosition(boolean force) {
        persistPlaybackPosition(force, getCurrentTime(), getDuration());
    }

    private void persistPlaybackPosition(boolean force, long position, long duration) {
        if (mCallback == null || getActivity() == null || mMediaPlayer == null || mVlcReleased) {
            return;
        }
        if (duration > 1L && position >= duration - 3000L) {
            clearResumePosition();
            mLastResumeSavePosition = -1L;
            return;
        }
        // Avoid repeated preference writes while the first seconds are loading.
        if (position <= 5000L) return;

        long now = System.currentTimeMillis();
        if (!force && mLastResumeSavePosition >= 0
                && Math.abs(position - mLastResumeSavePosition) < 5000L
                && now - mLastResumeSaveTime < 5000L) {
            return;
        }

        mResumeCleared = false;
        Context app = getActivity().getApplicationContext();
        StreamInfo info = mCallback.getInfo();
        PLAYBACK_STORAGE.execute(() -> PlaybackResumeStore.save(app, info, position));
        mLastResumeSavePosition = position;
        mLastResumeSaveTime = now;
    }

    private void clearResumePosition() {
        if (mResumeCleared || getActivity() == null || mCallback == null) return;
        mResumeCleared = true;
        Context app = getActivity().getApplicationContext();
        StreamInfo info = mCallback.getInfo();
        PLAYBACK_STORAGE.execute(() -> PlaybackResumeStore.clear(app, info));
    }

    private void resumeVideo() {
        if (getActivity() == null || mResumeApplied || mMediaPlayer == null) {
            return;
        }

        mDuration = mMediaPlayer.getLength();
        long resumePosition = mResumePosition == null ? 0L : mResumePosition;
        if (resumePosition <= 0L) {
            resumePosition = PlaybackResumeStore.get(getActivity(), mCallback.getInfo());
        }
        // Keep compatibility with an in-flight handoff from the old
        // process-global position, but never let it override a per-media one.
        if (resumePosition <= 0L) {
            resumePosition = PrefUtils.get(getActivity(), RESUME_POSITION, 0L);
        }

        if (mDuration <= 1L && resumePosition > 0L) {
            // Wait for LibVLC to publish the stream duration before marking
            // the resume request as consumed.
            return;
        }
        mResumeApplied = true;
        if (mDuration > 1L && resumePosition >= mDuration - 3000L) {
            clearResumePosition();
            return;
        }
        if (resumePosition > 0L) {
            setCurrentTime(resumePosition);
        }
    }

    private void play() {
        mMediaPlayer.play();
    }

    public void pause() {
        mMediaPlayer.pause();
    }

    /** Stop decoding before rebinding LibVLC to another display surface. */
    protected void stopVideoForSurfaceTransition() {
        if (mMediaPlayer != null && !mVlcReleased) {
            persistPlaybackPosition(true);
            mMediaPlayer.stop();
        }
    }

    /** Includes Opening and Buffering before LibVLC reports isPlaying(). */
    protected boolean wasPlaybackActive() {
        return mPlaybackActive || isPlaying();
    }

    protected boolean isPlaybackActive() {
        return mPlaybackActive;
    }

    public void togglePlayPause() {
        if (mEnded) {
            loadMedia();
        }

        if (mMediaPlayer.isPlaying()) {
            pause();
        } else {
            play();
        }
    }

    public void seekForwardClick() {
        seek(10000);
    }

    public void seekBackwardClick() {
        seek(-10000);
    }

    public void scaleClick() {
        if (mCurrentSize < SURFACE_ORIGINAL) {
            mCurrentSize++;
        } else {
            mCurrentSize = 0;
        }
        changeSurfaceSize(true);
        showOverlay();
    }

    protected void setCurrentTime(long time) {
        long duration = getDuration();
        if (duration <= 0 || mMediaPlayer == null || mVlcReleased) {
            return;
        }
        long clamped = Math.max(0L, Math.min(time, duration));
        try {
            // The torrent HTTP server supports range requests and will fetch
            // the pieces around the requested position. Do not reject seeks
            // merely because that position has not buffered yet.
            mMediaPlayer.setTime(clamped);
        } catch (IllegalStateException ignored) {
            // A surface/player transition may finish while the seek gesture
            // is being delivered.
        }
    }

    /** Seek entry point for Android media-session transport controls. */
    public void seekTo(long time) {
        setCurrentTime(time);
    }

    protected long getCurrentTime() {
        if (mMediaPlayer == null || mVlcReleased) {
            return 0;
        }
        try {
            return Math.max(0L, mMediaPlayer.getTime());
        } catch (IllegalStateException ignored) {
            return 0;
        }
    }

    protected long getDuration() {
        return mDuration;
    }

    public int getStreamerProgress() {
        if (mFullMediaAvailable && mDuration > 0) {
            return (int) Math.min(Integer.MAX_VALUE, mDuration);
        }
        if (mDuration <= 0 || mBufferedFileSize <= 0) return 0;
        return (int) Math.min(Integer.MAX_VALUE,
                Math.round(mDuration * (mBufferedBytes / (double) mBufferedFileSize)));
    }

    /**
     * Return the audio tracks exposed by LibVLC for the current media.
     */
    protected MediaPlayer.TrackDescription[] getAudioTracks() {
        return mMediaPlayer == null ? null : mMediaPlayer.getAudioTracks();
    }

    protected int getSelectedAudioTrack() {
        return mMediaPlayer == null ? -1 : mMediaPlayer.getAudioTrack();
    }

    protected boolean selectAudioTrack(int trackId) {
        if (mMediaPlayer == null || trackId < 0 || !mMediaPlayer.setAudioTrack(trackId)) {
            return false;
        }
        mUserSelectedAudioTrack = trackId;
        return true;
    }

    /**
     * Return the embedded subtitle tracks exposed by LibVLC for the current media.
     */
    protected MediaPlayer.TrackDescription[] getSubtitleTracks() {
        return mMediaPlayer == null ? null : mMediaPlayer.getSpuTracks();
    }

    protected int getSelectedSubtitleTrack() {
        return mMediaPlayer == null ? -1 : mMediaPlayer.getSpuTrack();
    }

    protected boolean selectSubtitleTrack(int trackId) {
        return mMediaPlayer != null && mMediaPlayer.setSpuTrack(trackId);
    }

    /** Current LibVLC playback rate; normal speed is {@code 1.0f}. */
    protected float getPlaybackRate() {
        if (mMediaPlayer == null || mVlcReleased) {
            return 1.0f;
        }
        try {
            return mMediaPlayer.getRate();
        } catch (IllegalStateException ignored) {
            return 1.0f;
        }
    }

    /** Set a supported LibVLC playback rate without resetting the stream. */
    protected boolean setPlaybackRate(float rate) {
        if (mMediaPlayer == null || mVlcReleased || rate <= 0f) {
            return false;
        }
        try {
            mMediaPlayer.setRate(rate);
            return true;
        } catch (IllegalStateException ignored) {
            return false;
        }
    }

    /**
     * Is a video currently playing with VLC
     *
     * @return true if video is played using VLC
     */
    protected boolean isPlaying() {
        if (mMediaPlayer == null || mVlcReleased) {
            return false;
        }
        try {
            return mMediaPlayer.isPlaying();
        } catch (IllegalStateException ignored) {
            return false;
        }
    }

    private void endReached() {
        mEnded = true;
        if (getActivity() != null && mCallback != null) {
            clearResumePosition();
        }
        onPlaybackEndReached();
    }

    public abstract void onPlaybackEndReached();

    private void handleHardwareAccelerationError() {
        saveVideoCurrentTime();
        mMediaPlayer.stop();
        onHardwareAccelerationError();
    }

    protected void changeSurfaceSize(boolean message) {
        SurfaceView activeSurface = getAttachedVideoSurface();
        int screenWidth = activeSurface.getWidth();
        int screenHeight = activeSurface.getHeight();
        if (screenWidth <= 1 || screenHeight <= 1) {
            // Never size an external Presentation from the tablet window. A
            // wrong fallback size recreates its SurfaceView and causes a black
            // frame on the first display transition.
            if (activeSurface != getVideoSurface()) {
                return;
            }
            screenWidth = getActivity().getWindow().getDecorView().getWidth();
            screenHeight = getActivity().getWindow().getDecorView().getHeight();
        }

        if (mMediaPlayer == null || screenWidth <= 1 || screenHeight <= 1) {
            return;
        }

        final IVLCVout vlcVout = mMediaPlayer.getVLCVout();
        vlcVout.setWindowSize(screenWidth, screenHeight);

        String aspectRatio = null;
        float scale = 0f;
        switch (mCurrentSize) {
            case SURFACE_FILL:
                aspectRatio = screenWidth + ":" + screenHeight;
                if (message) showPlayerInfo(getString(R.string.fill));
                break;
            case SURFACE_16_9:
                aspectRatio = "16:9";
                if (message) showPlayerInfo("16:9");
                break;
            case SURFACE_4_3:
                aspectRatio = "4:3";
                if (message) showPlayerInfo("4:3");
                break;
            case SURFACE_ORIGINAL:
                scale = 1f;
                if (message) showPlayerInfo(getString(R.string.original_size));
                break;
            case SURFACE_FIT_HORIZONTAL:
                if (message) showPlayerInfo(getString(R.string.fit_horizontal));
                break;
            case SURFACE_FIT_VERTICAL:
                if (message) showPlayerInfo(getString(R.string.fit_vertical));
                break;
            case SURFACE_BEST_FIT:
            default:
                if (message) showPlayerInfo(getString(R.string.best_fit));
                break;
        }

        // Modern LibVLC performs scaling itself. Do not call
        // SurfaceHolder.setFixedSize here: it destroys and recreates the
        // SurfaceView, which breaks the first tablet/HDMI handoff.

        // The direct IVLCVout path used by this legacy UI does not create
        // LibVLC's VideoHelper, so setVideoScale() would be a no-op. Drive the
        // native scaler directly instead.
        mMediaPlayer.setAspectRatio(aspectRatio);
        mMediaPlayer.setScale(scale);
    }

    protected void seek(int delta) {
        if (mMediaPlayer == null || mVlcReleased || getDuration() <= 0) return;

        long position = getCurrentTime() + delta;
        if (position < 0) position = 0;
        setCurrentTime(position);
        showOverlay();
        onProgressChanged(getCurrentTime(), getDuration());
        mSubtitleRefreshNeeded = true;
    }

    protected void setLastSubtitleCaption(Caption sub) {
        mLastSub = sub;
        mSubtitleRefreshNeeded = true;
    }

    protected void progressSubtitleCaption() {
        progressSubtitleCaption(getCurrentTime());
    }

    protected void progressSubtitleCaption(long position) {
        if (mSubs == null) return;
        long time = position - mSubtitleOffset;
        int key = (int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, time));
        Map.Entry<Integer, Caption> entry = mSubs.captions.floorEntry(key);
        Caption caption = entry != null && time <= entry.getValue().end.getMilliseconds()
                ? entry.getValue() : null;
        if (caption != mLastSub || mSubtitleRefreshNeeded) {
            mLastSub = caption;
            mSubtitleRefreshNeeded = false;
            showTimedCaptionText(caption);
        }
    }

    private void onSubtitleLanguageSelected(String language) {
        if (mCurrentSubsLang != null && (language == null || mCurrentSubsLang.equals(language))) {
            return;
        }

        mCurrentSubsLang = language;
        mCallback.getInfo().setSubtitleLanguage(mCurrentSubsLang);
        // Do not render an embedded track underneath Popcorn's downloaded
        // subtitle overlay.
        selectSubtitleTrack(-1);

        if (mCurrentSubsLang.equals(SubsProvider.SUBTITLE_LANGUAGE_NONE)) {
            mSubs = null;
            onSubtitleEnabledStateChanged(false);
            return;
        }

        if (mMedia == null || mMedia.subtitles == null || mMedia.subtitles.size() == 0) {
            mSubs = null;
            onSubtitleEnabledStateChanged(false);
            throw new IllegalArgumentException("Media doesn't have subtitle");
        }

        if (!mMedia.subtitles.containsKey(mCurrentSubsLang)) {
            mSubs = null;
            onSubtitleEnabledStateChanged(false);
            throw new IllegalArgumentException("Media doesn't have subtitle with specified language");
        }

        showTimedCaptionText(null);
        loadOrDownloadSubtitle();
    }

    private void loadOrDownloadSubtitle() {
        if (mMedia == null || mCurrentSubsLang == null
                || mCurrentSubsLang.equals(SubsProvider.SUBTITLE_LANGUAGE_NONE)
                || providerManager.getCurrentSubsProvider() == null) return;

        SubtitleDownloader subtitleDownloader = new SubtitleDownloader(
                providerManager.getCurrentSubsProvider(),
                getActivity(), mCallback.getInfo(), mCurrentSubsLang);
        subtitleDownloader.setSubtitleDownloaderListener(this);

        try {
            mSubsFile = SubtitleDownloader.getDownloadedSubtitleFile(getActivity(), mMedia, mCurrentSubsLang);
            if (mSubsFile != null && mSubsFile.exists()) {
                subtitleDownloader.parseSubtitle(mSubsFile);
            }
        }
        catch (FileNotFoundException e) {
            subtitleDownloader.downloadSubtitle();
        }
    }

    /**
     * This callback is called when the native vout call request a new Layout.
     *
     * @param vlcVout vlcVout
     * @param width Frame width
     * @param height Frame height
     * @param visibleWidth Visible frame width
     * @param visibleHeight Visible frame height
     * @param sarNum Surface aspect ratio numerator
     * @param sarDen Surface aspect ratio denominator
     */
    @Override
    public void onNewVideoLayout(
        IVLCVout vlcVout, int width, int height, int visibleWidth, int visibleHeight, int sarNum, int sarDen) {
        if (width * height <= 0) {
            return;
        }

        // store video size
        mVideoWidth = width;
        mVideoHeight = height;
        mVideoVisibleWidth  = visibleWidth;
        mVideoVisibleHeight = visibleHeight;
        mSarNum = sarNum;
        mSarDen = sarDen;

        // LibVLC can report the video dimensions before Android has completed
        // the first layout pass. Resize on the UI queue once the view has real
        // window dimensions.
        getAttachedVideoSurface().post(new Runnable() {
            @Override
            public void run() {
                changeSurfaceLayout();
            }
        });
    }

    /**
     * Called when subtitle for current media successfully loaded or disabled.
     * @param enabled Whether subtitle is loaded or disabled.
     */
    protected void onSubtitleEnabledStateChanged(boolean enabled) {}

    @Override
    public void onSurfacesCreated(IVLCVout ivlcVout) { }

    @Override
    public void onSurfacesDestroyed(IVLCVout ivlcVout) { }

    /**
     * Prefer the media's original/native audio track. Torrent files often
     * expose an English and a Russian dub; the old LibVLC default selected the
     * first track, which made Russian start automatically.
     */
    private void configurePreferredAudioTrack() {
        if (mAudioTrackConfigured || mMediaPlayer == null || mVlcReleased) {
            return;
        }

        MediaPlayer.TrackDescription[] tracks = mMediaPlayer.getAudioTracks();
        if (tracks == null || tracks.length == 0) {
            return;
        }

        int selected = findAudioTrack(tracks, "original");
        if (mUserSelectedAudioTrack != Integer.MIN_VALUE) {
            for (MediaPlayer.TrackDescription track : tracks) {
                if (track.id == mUserSelectedAudioTrack) {
                    selected = track.id;
                    break;
                }
            }
        }
        if (selected < 0) {
            selected = findAudioTrack(tracks, "english");
        }
        if (selected < 0) {
            // Keep a non-Russian track if the file has another native-language
            // track without an explicit Original label.
            for (MediaPlayer.TrackDescription track : tracks) {
                if (track.id >= 0 && track.name != null && !isRussianTrack(track.name)) {
                    selected = track.id;
                    break;
                }
            }
        }
        if (selected < 0) {
            for (MediaPlayer.TrackDescription track : tracks) {
                if (track.id >= 0) {
                    selected = track.id;
                    break;
                }
            }
        }
        if (selected < 0) {
            return;
        }

        mAudioTrackConfigured = true;
        try {
            mMediaPlayer.setAudioTrack(selected);
            Timber.d("Selected preferred audio track: " + selected);
        } catch (IllegalStateException ignored) {
            mAudioTrackConfigured = false;
        }
    }

    private int findAudioTrack(MediaPlayer.TrackDescription[] tracks, String language) {
        for (MediaPlayer.TrackDescription track : tracks) {
            if (track.id < 0 || track.name == null) {
                continue;
            }
            String name = track.name.toLowerCase(Locale.ENGLISH);
            if ("original".equals(language)
                    && (name.contains("original") || name.contains("native")
                    || name.contains("default") || name.matches(".*\\b(und|unknown)\\b.*"))) {
                return track.id;
            }
            if ("english".equals(language)
                    && (name.contains("english") || name.matches(".*\\b(en|eng)\\b.*"))) {
                return track.id;
            }
        }
        return -1;
    }

    private boolean isRussianTrack(String name) {
        String normalized = name.toLowerCase(Locale.ENGLISH);
        return normalized.contains("russian") || normalized.matches(".*\\b(rus|ru)\\b.*")
                || normalized.contains("рус");
    }

    @Override
    public void onEvent(MediaPlayer.Event event) {
        if (mVlcReleased || mMediaPlayer == null) {
            return;
        }
        switch (event.type) {
            case MediaPlayer.Event.Playing:
                Timber.d("Video playback started");
                mPlaybackActive = true;
                getAttachedVideoSurface().getHolder().setKeepScreenOn(true);
                configurePreferredAudioTrack();
                mDuration = mMediaPlayer.getLength();
                applyPendingRouteResume();
                resumeVideo();
                setProgressVisible(false);
                changeSurfaceSize(false);
                showOverlay();
                updatePlayPauseState();
                break;
            case MediaPlayer.Event.Paused:
                mPlaybackActive = false;
                getAttachedVideoSurface().getHolder().setKeepScreenOn(false);
                saveVideoCurrentTime();
                updatePlayPauseState();
                break;
            case MediaPlayer.Event.Stopped:
                mPlaybackActive = false;
                getAttachedVideoSurface().getHolder().setKeepScreenOn(false);
                updatePlayPauseState();
                break;
            case MediaPlayer.Event.EndReached:
                mPlaybackActive = false;
                endReached();
                updatePlayPauseState();
                break;
            case MediaPlayer.Event.EncounteredError:
                Timber.e("Video playback failed");
                mPlaybackActive = false;
                mPendingRouteResumePosition = -1L;
                Runnable routeReady = mPendingRouteReady;
                mPendingRouteReady = null;
                mPendingRoutePauseAfterSeek = false;
                getAttachedVideoSurface().getHolder().setKeepScreenOn(false);
                if (routeReady != null) {
                    routeReady.run();
                }
                onErrorEncountered();
                updatePlayPauseState();
                break;
            case MediaPlayer.Event.Opening:
                mPlaybackActive = true;
                setProgressVisible(true);
                break;
            case MediaPlayer.Event.TimeChanged:
            case MediaPlayer.Event.PositionChanged:
                // The periodic update reads the native clock at a bounded rate.
                // Per-event UI and preference writes can overwhelm Android TV.
                break;
        }
    }

    private void changeSurfaceLayout() {
        changeSurfaceSize(false);
    }

    @Override
    public void onStreamPrepared(Torrent torrent) { }

    @Override
    public void onStreamStarted(Torrent torrent) { }

    @Override
    public void onStreamStopped() { }

    @Override
    public void onStreamError(Torrent torrent, Exception e) { }

    @Override
    public void onStreamReady(Torrent torrent) { }

    @Override
    public void onServerReady(String url) { }

    @Override
    public void onStreamProgress(Torrent torrent, StreamStatus streamStatus) {
        if (streamStatus == null) return;
        mBufferedBytes = streamStatus.contiguousBytes;
        mBufferedFileSize = streamStatus.fileSize;
    }

    public interface Callback {
        Long getResumePosition();
        StreamInfo getInfo();
        TorrentService getService();
    }

    @Override
    public void onCreateOptionsMenu(Menu menu, MenuInflater inflater) {
        super.onCreateOptionsMenu(menu, inflater);
        inflater.inflate(R.menu.activity_player, menu);
        menu.findItem(R.id.action_reload).setVisible(mShowReload);
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        int i = item.getItemId();
        if (i == R.id.action_reload) {
            mMediaPlayer.stop();
            Canvas canvas = new Canvas();
            canvas.drawColor(0, PorterDuff.Mode.CLEAR);
            getVideoSurface().draw(canvas);
            loadMedia();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    protected void subsClick() {
        boolean hasExternalSubtitles = mMedia != null && mMedia.subtitles != null
                && mMedia.subtitles.size() > 0;
        MediaPlayer.TrackDescription[] embeddedTracks = getSubtitleTracks();
        boolean hasEmbeddedSubtitles = embeddedTracks != null && embeddedTracks.length > 0;
        if (!hasExternalSubtitles && !hasEmbeddedSubtitles) {
            return;
        }
        if (getChildFragmentManager().findFragmentByTag("overlay_fragment") != null) return;

        final List<String> subsOptions = new ArrayList<>();
        final int embeddedOption = hasEmbeddedSubtitles ? subsOptions.size() : -1;
        if (hasEmbeddedSubtitles) {
            subsOptions.add(getString(R.string.embedded_subtitle_track));
        }
        final int languageOption = hasExternalSubtitles ? subsOptions.size() : -1;
        if (hasExternalSubtitles) {
            subsOptions.add(getString(R.string.subtitle_language));
        }
        final int sizeOption = subsOptions.size();
        subsOptions.add(getString(R.string.subtitle_size));
        final int timingOption = subsOptions.size();
        subsOptions.add(getString(R.string.subtitle_timing));

        StringArraySelectorDialogFragment.show(
                getChildFragmentManager(), R.string.subtitle_settings,
                subsOptions.toArray(new String[subsOptions.size()]), -1,
                new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int position) {
                        if (position == embeddedOption) {
                            showEmbeddedSubtitleTracks();
                        } else if (position == languageOption) {
                            subsLanguageSettings();
                        } else if (position == sizeOption) {
                            subsSizeSettings();
                        } else if (position == timingOption) {
                            subsTimingSettings();
                        }
                    }
                });
    }

    private void showEmbeddedSubtitleTracks() {
        final MediaPlayer.TrackDescription[] tracks = getSubtitleTracks();
        if (tracks == null || tracks.length == 0) {
            return;
        }

        String[] names = new String[tracks.length];
        int selected = 0;
        int selectedTrack = getSelectedSubtitleTrack();
        for (int i = 0; i < tracks.length; i++) {
            if (tracks[i].id == -1) {
                names[i] = getString(R.string.no_subs);
            } else {
                names[i] = tracks[i].name == null || tracks[i].name.length() == 0
                        ? getString(R.string.subtitle_track_number, i + 1)
                        : tracks[i].name;
            }
            if (tracks[i].id == selectedTrack) {
                selected = i;
            }
        }

        StringArraySelectorDialogFragment.showSingleChoice(
                getChildFragmentManager(), R.string.embedded_subtitle_track, names, selected,
                new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int position) {
                        if (position >= 0 && position < tracks.length
                                && selectSubtitleTrack(tracks[position].id)) {
                            mSubs = null;
                            mCurrentSubsLang = SubsProvider.SUBTITLE_LANGUAGE_NONE;
                            if (mCallback.getInfo() != null) {
                                mCallback.getInfo().setSubtitleLanguage(mCurrentSubsLang);
                            }
                            showTimedCaptionText(null);
                            onSubtitleEnabledStateChanged(tracks[position].id != -1);
                        }
                        dialog.dismiss();
                    }
                });
    }

    private void subsLanguageSettings() {
        String[] subtitles = mMedia.subtitles.keySet().toArray(new String[mMedia.subtitles.size()]);
        Arrays.sort(subtitles);
        final String[] adapterSubtitles = new String[subtitles.length + 2];
        System.arraycopy(subtitles, 0, adapterSubtitles, 1, subtitles.length);

        adapterSubtitles[0] = SubsProvider.SUBTITLE_LANGUAGE_NONE;
        adapterSubtitles[adapterSubtitles.length - 1] = "custom";
        String[] readableNames = new String[adapterSubtitles.length];

        for (int i = 0; i < readableNames.length - 1; i++) {
            String language = adapterSubtitles[i];
            if (language.equals(SubsProvider.SUBTITLE_LANGUAGE_NONE)) {
                readableNames[i] = getString(R.string.no_subs);
            } else {
                Locale locale = LocaleUtils.toLocale(language);
                readableNames[i] = locale.getDisplayName(locale);
            }
        }

        readableNames[readableNames.length - 1] = "Custom..";

        StringArraySelectorDialogFragment.showSingleChoice(
            getChildFragmentManager(),
            R.string.subtitles,
            readableNames,
            Arrays.asList(adapterSubtitles).indexOf(mCurrentSubsLang),
            new DialogInterface.OnClickListener() {
                @Override
                public void onClick(final DialogInterface dialog, int position) {
                    if (position == adapterSubtitles.length - 1) {
                        FileSelectorDialogFragment.show(getChildFragmentManager(), new FileSelectorDialogFragment.Listener() {
                            @Override
                            public void onFileSelected(File f) {
                                if (!f.getPath().endsWith(".srt")) {
                                    Snackbar.make(mRootView, R.string.unknown_error, Snackbar.LENGTH_SHORT).show();
                                    return;
                                }
                                FileSelectorDialogFragment.hide();
                                mSubsFile = f;
                                dialog.dismiss();
                            }
                        });
                        return;
                    }
                    onSubtitleLanguageSelected(adapterSubtitles[position]);
                    dialog.dismiss();
                }
            });
    }

    private void subsSizeSettings() {
        Bundle args = new Bundle();
        args.putString(NumberPickerDialogFragment.TITLE, getString(R.string.subtitle_size));
        args.putInt(NumberPickerDialogFragment.MAX_VALUE, 60);
        args.putInt(NumberPickerDialogFragment.MIN_VALUE, SUBTITLE_MINIMUM_SIZE);
        args.putInt(NumberPickerDialogFragment.DEFAULT_VALUE, getResources().getInteger(R.integer.player_subtitles_default_text_size));

        NumberPickerDialogFragment dialogFragment = new NumberPickerDialogFragment();
        dialogFragment.setArguments(args);
        dialogFragment.setOnResultListener(new NumberPickerDialogFragment.ResultListener() {
            @Override
            public void onNewValue(int value) {
                updateSubtitleSize(value);
            }
        });
        dialogFragment.show(getChildFragmentManager(), "overlay_fragment");
    }

    private void subsTimingSettings() {
        Bundle args = new Bundle();
        args.putString(NumberPickerDialogFragment.TITLE, getString(R.string.subtitle_timing));
        args.putInt(NumberPickerDialogFragment.MAX_VALUE, 3600);
        args.putInt(NumberPickerDialogFragment.MIN_VALUE, -3600);
        args.putInt(NumberPickerDialogFragment.DEFAULT_VALUE, mSubtitleOffset / 60);
        args.putBoolean(NumberPickerDialogFragment.FOCUSABLE, true);

        NumberPickerDialogFragment dialogFragment = new NumberPickerDialogFragment();
        dialogFragment.setArguments(args);
        dialogFragment.setOnResultListener(new NumberPickerDialogFragment.ResultListener() {
            @Override
            public void onNewValue(int value) {
                mSubtitleOffset = value * 60;
                showTimedCaptionText(null);
                mSubtitleRefreshNeeded = true;
            }
        });
        dialogFragment.show(getChildFragmentManager(), "overlay_fragment");
    }

    protected abstract void updateSubtitleSize(int size);

    @Override
    public void onSubtitleDownloadCompleted(boolean isSuccessful, TimedTextObject subtitleFile) {
        onSubtitleEnabledStateChanged(isSuccessful);
        mSubs = subtitleFile;
        mLastSub = null;
        mSubtitleRefreshNeeded = true;
    }

    private BeamDeviceListener mDeviceListener = new BeamDeviceListener() {

        @Override
        public void onDeviceReady(ConnectableDevice device) {
            super.onDeviceReady(device);

            if (FragmentUtil.isNotAdded(BaseVideoPlayerFragment.this)){
                return;
            }
            
            startBeamPlayerActivity();

            getActivity().finish();
        }
    };

    public abstract void startBeamPlayerActivity();
}
