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

package butter.droid.activities;

import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import android.os.Bundle;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import androidx.annotation.NonNull;
import android.text.TextUtils;
import android.view.MenuItem;

import org.videolan.libvlc.util.AndroidUtil;

import java.io.FileNotFoundException;
import java.lang.ref.WeakReference;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

import butter.droid.MobileButterApplication;
import butter.droid.R;
import butter.droid.activities.base.ButterBaseActivity;
import butter.droid.base.fragments.BaseVideoPlayerFragment;
import butter.droid.base.torrent.StreamInfo;
import butter.droid.base.torrent.TorrentService;
import butter.droid.fragments.VideoPlayerFragment;
import timber.log.Timber;

public class VideoPlayerActivity extends ButterBaseActivity implements VideoPlayerFragment.Callback {

    private VideoPlayerFragment mFragment;
    private StreamInfo mStreamInfo;
    private String mTitle = "";
    private Long mResumePosition;
    private static final long MEDIA_SESSION_UPDATE_INTERVAL_MS = 1000L;

    private boolean mTorrentReleased;
    private MediaSession mMediaSession;
    private int mLastMediaSessionState = -1;
    private long mLastMediaSessionPosition = -1L;
    private long mLastMediaSessionUpdateTime = 0L;
    private static WeakReference<VideoPlayerActivity> sActivePlayer = new WeakReference<>(null);

    public static Intent startActivity(Context context, @NonNull StreamInfo info) {
        return startActivity(context, info, 0);
    }

    public static Intent startActivity(Context context, @NonNull StreamInfo info, long resumePosition) {
        Intent i = new Intent(context, VideoPlayerActivity.class);

        if (info == null){
            throw new IllegalArgumentException("StreamInfo must not be null");
        }

        i.putExtra(INFO, info);
        i.putExtra(BaseVideoPlayerFragment.RESUME_POSITION, resumePosition);
        context.startActivity(i);
        return i;
    }

    public final static String INFO = "stream_info";

    /** Whether this process still owns an embedded player that can be restored. */
    public static boolean hasActivePlayer() {
        VideoPlayerActivity player = sActivePlayer.get();
        return player != null && !player.isFinishing() && player.mFragment != null;
    }

    /** Bring the retained player Activity back above the catalog without recreating it. */
    public static boolean returnToActivePlayer(Context context) {
        if (!hasActivePlayer()) {
            return false;
        }
        Intent intent = new Intent(context, VideoPlayerActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        context.startActivity(intent);
        return true;
    }

    /**
     * A second title cannot share the single TorrentService stream. Release a
     * hidden player before its new StreamLoadingActivity starts the replacement.
     */
    public static void stopActivePlayerForReplacement() {
        VideoPlayerActivity player = sActivePlayer.get();
        if (player != null && !player.isFinishing()) {
            player.stopPlaybackForReplacement();
        }
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        MobileButterApplication.getAppContext()
                .getComponent()
                .inject(this);

        super.onCreate(savedInstanceState);
        initializeLayout(R.layout.activity_videoplayer);
        getOnBackPressedDispatcher().addCallback(this, new androidx.activity.OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() { leavePlayer(); }
        });

        mFragment = (VideoPlayerFragment) getSupportFragmentManager().findFragmentById(R.id.video_fragment);

        setShowCasting(true);

        mResumePosition = getIntent().getLongExtra(BaseVideoPlayerFragment.RESUME_POSITION, 0);
        mStreamInfo = getIntent().getParcelableExtra(INFO);

        if (TextUtils.equals(getIntent().getAction(), Intent.ACTION_VIEW)) {
            Uri data = getIntent().getData();
            if (data == null) {
                finish();
                return;
            }
            String location = data.toString();
            if (location.startsWith("vlc://")) {
                location = location.substring(6);
            } else if (data.getScheme() == null) {
                location = AndroidUtil.PathToUri(data.getPath()).toString();
            }
            mStreamInfo = new StreamInfo("");
            mStreamInfo.setVideoLocation(location);
            Bundle extras = getIntent().getExtras();
            if (extras != null) mResumePosition = extras.getLong("position", -1);
        }

        if(mStreamInfo == null) {
            finish();
            return;
        }

        mTitle = mStreamInfo.getTitle() == null ? getString(R.string.the_video) : mStreamInfo.getTitle();
        sActivePlayer = new WeakReference<>(this);
        createMediaSession();
        mFragment.onMediaReady();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        StreamInfo replacement = intent.getParcelableExtra(INFO);
        if (replacement == null) {
            return;
        }

        // VideoPlayerActivity is singleTask. This is a defensive fallback for
        // direct launches which bypass StreamLoadingActivity's handoff. Release
        // the old stream before recreation; marking it released first leaked
        // that single TorrentService slot indefinitely.
        releaseTorrentOwnership();
        setIntent(intent);
        recreate();
    }

    @android.annotation.TargetApi(Build.VERSION_CODES.LOLLIPOP)
    private void createMediaSession() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP || mMediaSession != null) {
            return;
        }
        mMediaSession = new MediaSession(this, "PopcornTVPlayer");
        mMediaSession.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS
                | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        mMediaSession.setCallback(new MediaSession.Callback() {
            @Override
            public void onPlay() {
                if (mFragment != null) {
                    mFragment.togglePlayPause();
                }
            }

            @Override
            public void onPause() {
                if (mFragment != null) {
                    mFragment.pause();
                }
            }

            @Override
            public void onSeekTo(long position) {
                if (mFragment != null) {
                    mFragment.seekTo(position);
                }
            }

            @Override
            public void onFastForward() {
                if (mFragment != null) {
                    mFragment.seekForwardClick();
                }
            }

            @Override
            public void onRewind() {
                if (mFragment != null) {
                    mFragment.seekBackwardClick();
                }
            }
        });
        mMediaSession.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, mTitle)
                .build());
        mMediaSession.setActive(true);
        updateMediaSession(false, 0L, 0L);
    }

    /** Receive state from the embedded LibVLC fragment for system controls. */
    @android.annotation.TargetApi(Build.VERSION_CODES.LOLLIPOP)
    public void updateMediaSession(boolean playing, long position, long duration) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP || mMediaSession == null) {
            return;
        }
        long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SEEK_TO
                | PlaybackState.ACTION_FAST_FORWARD | PlaybackState.ACTION_REWIND;
        int state = playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED;
        long safePosition = Math.max(0L, position);
        long now = SystemClock.elapsedRealtime();

        // LibVLC can emit PositionChanged far more often than the system UI
        // needs. Publishing every event floods MediaSessionService and pegs
        // the app process; publish transitions immediately and progress at
        // most once per second.
        if (state == mLastMediaSessionState
                && now - mLastMediaSessionUpdateTime < MEDIA_SESSION_UPDATE_INTERVAL_MS
                && Math.abs(safePosition - mLastMediaSessionPosition) < 1000L) {
            return;
        }

        mLastMediaSessionState = state;
        mLastMediaSessionPosition = safePosition;
        mLastMediaSessionUpdateTime = now;
        mMediaSession.setPlaybackState(new PlaybackState.Builder()
                .setActions(actions)
                .setState(state, safePosition, playing ? 1f : 0f, now)
                .build());
    }

    @android.annotation.TargetApi(Build.VERSION_CODES.LOLLIPOP)
    private void releaseMediaSession() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && mMediaSession != null) {
            mMediaSession.setActive(false);
            mMediaSession.release();
            mMediaSession = null;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if(null != mService && mService.checkStopped())
            finish();
    }

    @Override
    protected void onPause() {
        // Keep the player/service listener alive while Home or another app is
        // in the foreground; returning should continue the same stream.
        super.onPause();
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode);
        if (mFragment != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            mFragment.setPictureInPictureMode(isInPictureInPictureMode);
        }
    }

    @Override
    protected void onDestroy() {
        if (sActivePlayer.get() == this) {
            sActivePlayer = new WeakReference<>(null);
        }
        releaseMediaSession();
        releaseTorrentOwnership();
        super.onDestroy();
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getItemId()) {
            case android.R.id.home:
                leavePlayer();
                return true;
        }
        return super.onOptionsItemSelected(item);
    }


    /**
     * Return to the catalog without finishing this Activity. The retained
     * LibVLC surface and TorrentService therefore keep the current playback
     * running; MainActivity exposes a toolbar action to return here.
     */
    private void leavePlayer() {
        Intent intent = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(intent);
    }

    /** End playback deliberately and return to the catalog, not the transient loader. */
    public void stopPlayback() {
        stopPlaybackForReplacement();
        Intent intent = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(intent);
    }

    private void stopPlaybackForReplacement() {
        releaseTorrentOwnership();
        finish();
    }

    private void releaseTorrentOwnership() {
        if (mTorrentReleased || mService == null || mStreamInfo == null) {
            return;
        }
        mTorrentReleased = true;
        if (mService.isManagedPlayback(mStreamInfo.getTorrentUrl(), mStreamInfo.getTorrentFile())) {
            // A queued download owns its torrent and should continue through
            // the queue after playback releases it.
            mService.releaseManagedPlayback(mStreamInfo.getTorrentUrl(), mStreamInfo.getTorrentFile());
        } else {
            // An ordinary stream has no purpose once its player is actually
            // destroyed. Leaving the player uses leavePlayer() instead and
            // therefore never reaches this cleanup path.
            mService.stopStreaming();
        }
    }

    @Override
    public Long getResumePosition() {
        return mResumePosition;
    }

    @Override
    public StreamInfo getInfo() {
        return mStreamInfo;
    }

    @Override
    public TorrentService getService() {
        return mService;
    }

    @Override
    public void onTorrentServiceDisconnected() {
        // TorrentBaseActivity invokes this callback before clearing mService,
        // but a stop/unbind race can still leave it null.
        if (mFragment != null && mService != null) {
            mService.removeListener(mFragment);
        }
        super.onTorrentServiceDisconnected();
    }

    @Override
    public void onTorrentServiceConnected() {
        super.onTorrentServiceConnected();

        if(mService.checkStopped()) {
            finish();
            return;
        }

        if (mFragment != null) {
            mService.addListener(mFragment);
        }
    }

}

