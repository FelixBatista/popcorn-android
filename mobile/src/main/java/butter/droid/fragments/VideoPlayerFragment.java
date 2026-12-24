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

package butter.droid.fragments;

import android.annotation.TargetApi;
import android.app.AlertDialog;
import android.app.Presentation;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.hardware.display.DisplayManager;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import androidx.annotation.Nullable;
import androidx.core.view.GestureDetectorCompat;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import android.text.Html;
import android.text.SpannableStringBuilder;
import android.text.style.ForegroundColorSpan;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Display;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.Animation;
import android.view.animation.AnimationUtils;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ProgressBar;
import android.widget.RelativeLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import com.github.se_bastiaan.torrentstream.StreamStatus;
import com.github.se_bastiaan.torrentstream.Torrent;

import org.videolan.libvlc.MediaPlayer;

import butter.droid.MobileButterApplication;
import butter.droid.R;
import butter.droid.activities.BeamPlayerActivity;
import butter.droid.activities.VideoPlayerActivity;
import butter.droid.base.content.preferences.DefaultPlayer;
import butter.droid.base.content.preferences.Prefs;
import butter.droid.base.fragments.BaseVideoPlayerFragment;
import butter.droid.base.fragments.dialog.StringArraySelectorDialogFragment;
import butter.droid.base.subs.Caption;
import butter.droid.base.utils.AnimUtils;
import butter.droid.base.utils.FragmentUtil;
import butter.droid.base.utils.LocaleUtils;
import butter.droid.base.utils.PixelUtils;
import butter.droid.base.utils.PrefUtils;
import butter.droid.base.utils.StringUtils;
import butter.droid.base.utils.VersionUtils;
import butter.droid.widget.StrokedRobotoTextView;
import butterknife.BindView;
import butterknife.ButterKnife;
import butterknife.OnClick;

public class VideoPlayerFragment extends BaseVideoPlayerFragment implements View.OnSystemUiVisibilityChangeListener {

    private static final int MENU_AUDIO_TRACK = 0x7101;
    private static final int MENU_EXTERNAL_DISPLAY = 0x7102;
    private static final int MENU_PLAYBACK_SPEED = 0x7103;
    private static final int MENU_PICTURE_IN_PICTURE = 0x7104;
    private static final int MENU_OPEN_EXTERNAL = 0x7105;
    private static final float[] PLAYBACK_SPEEDS = {0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f};

    @BindView(R.id.toolbar)
    Toolbar mToolbar;
    @BindView(R.id.progress_indicator)
    ProgressBar mProgressIndicator;
    @BindView(R.id.video_surface)
    SurfaceView videoSurface;
    @BindView(R.id.subtitle_text)
    StrokedRobotoTextView mSubtitleText;
    @BindView(R.id.control_layout)
    RelativeLayout mControlLayout;
    @BindView(R.id.player_info)
    TextView mPlayerInfo;
    @BindView(R.id.control_bar)
    butter.droid.widget.ButterSeekBar mControlBar;
    @BindView(R.id.play_button)
    ImageButton mPlayButton;
    @BindView(R.id.forward_button)
    ImageButton mForwardButton;
    @BindView(R.id.rewind_button)
    ImageButton mRewindButton;
    @BindView(R.id.subs_button)
    ImageButton mSubsButton;
    @BindView(R.id.current_time)
    TextView mCurrentTimeTextView;
    @BindView(R.id.length_time)
    TextView lengthTime;
    View mDecorView;

    private AudioManager mAudioManager;
    private GestureDetectorCompat mGestureDetector;

    private long mLastSystemShowTime = System.currentTimeMillis();

    private static final int FADE_OUT_OVERLAY = 5000;
    private static final int FADE_OUT_INFO = 1000;

    private int mLastSystemUIVisibility;
    private boolean mOverlayVisible = true;

    private Handler mDisplayHandler;
    private ExternalDisplayController mExternalDisplayController;

    private static final int TOUCH_NONE = 0;
    private static final int TOUCH_VOLUME = 1;
    private static final int TOUCH_BRIGHTNESS = 2;
    private static final int TOUCH_SEEK = 3;
    private int mTouchAction;
    private int mSurfaceYDisplayRange;
    private float mTouchY, mTouchX;

    private int mAudioMax;
    private float mVol;

    private boolean mIsFirstBrightnessGesture = true;
    private float mRestoreAutoBrightness = -1f;

    private final GestureDetector.SimpleOnGestureListener mGestureListener =
            new GestureDetector.SimpleOnGestureListener() {
        @Override
        public boolean onDoubleTap(MotionEvent e) {
            togglePlayPause();
            return true;
        }

        @Override
        public boolean onDown(MotionEvent e) {
            return true;
        }

        @Override
        public boolean onSingleTapConfirmed(MotionEvent e) {
            if (mTouchAction == TOUCH_NONE) {
                if (!mOverlayVisible) {
                    showOverlay();
                } else {
                    hideOverlay();
                }
            } else {
                showOverlay();
            }
            return true;
        }
    };

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        MobileButterApplication.getAppContext()
                .getComponent()
                .inject(this);
        mShowReload = true;
    }

    @Override
    public View onCreateView(LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_videoplayer, container, false);
    }

    @TargetApi(Build.VERSION_CODES.LOLLIPOP)
    @Override
    public void onViewCreated(View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        view.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                return onTouchEvent(event);
            }
        });
        ButterKnife.bind(this, view);

        if (LocaleUtils.isRTL(LocaleUtils.getCurrent())) {
            Drawable forward = mForwardButton.getDrawable();
            Drawable rewind = mRewindButton.getDrawable();
            mRewindButton.setImageDrawable(forward);
            mForwardButton.setImageDrawable(rewind);
        }

        int color = getResources().getColor(R.color.primary);
        LayerDrawable progressDrawable;
        if (!VersionUtils.isLollipop()) {
            progressDrawable = (LayerDrawable) getResources().getDrawable(R.drawable.scrubber_progress_horizontal);
        } else {
            if (mControlBar.getProgressDrawable() instanceof StateListDrawable) {
                StateListDrawable stateListDrawable = (StateListDrawable) mControlBar.getProgressDrawable();
                progressDrawable = (LayerDrawable) stateListDrawable.getCurrent();
            } else {
                progressDrawable = (LayerDrawable) mControlBar.getProgressDrawable();
            }
        }
        progressDrawable.findDrawableByLayerId(android.R.id.progress).setColorFilter(color, PorterDuff.Mode.SRC_IN);
        progressDrawable.findDrawableByLayerId(android.R.id.secondaryProgress).setColorFilter(color, PorterDuff.Mode.SRC_IN);

        mControlBar.setProgressDrawable(progressDrawable);
        mControlBar.getThumbDrawable().setColorFilter(color, PorterDuff.Mode.SRC_IN);

        mGestureDetector = new GestureDetectorCompat(getActivity(), mGestureListener);
        mGestureDetector.setOnDoubleTapListener(mGestureListener);
    }

    @TargetApi(Build.VERSION_CODES.LOLLIPOP)
    @Override
    public void onActivityCreated(@Nullable Bundle savedInstanceState) {
        super.onActivityCreated(savedInstanceState);
        setRetainInstance(true);

        getAppCompatActivity().setSupportActionBar(mToolbar);

        videoSurface.setVisibility(View.VISIBLE);

        mToolbar.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                onTouchEvent(event);
                return true;
            }
        });

		/* Services and miscellaneous */
        mAudioManager = (AudioManager) getActivity().getSystemService(Context.AUDIO_SERVICE);
        mAudioMax = mAudioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);

        mDisplayHandler = new Handler(Looper.getMainLooper());

        mDecorView = getActivity().getWindow().getDecorView();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.HONEYCOMB) {
            mDecorView.setOnSystemUiVisibilityChangeListener(this);
        }

        if (Build.VERSION.SDK_INT > Build.VERSION_CODES.JELLY_BEAN_MR2) {
            getActivity().getWindow().addFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS);
            getActivity().getWindow().addFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION);
            mToolbar.setLayoutParams(new RelativeLayout.LayoutParams(RelativeLayout.LayoutParams.MATCH_PARENT,
                    getResources().getDimensionPixelSize(R.dimen.abc_action_bar_default_height_material) +
                            PixelUtils.getStatusBarHeight(getActivity())));
            mToolbar.setPadding(mToolbar.getPaddingLeft(), PixelUtils.getStatusBarHeight(getActivity()), mToolbar.getPaddingRight(),
                    mToolbar.getPaddingBottom());
        }

        if(getAppCompatActivity().getSupportActionBar() != null) {
            if (null != mCallback.getInfo()) {
                if (mMedia != null && mMedia.title != null) {
                    if (null != mCallback.getInfo().getQuality()) {
                        getAppCompatActivity().getSupportActionBar().setTitle(
                                getString(R.string.now_playing) + ": " + mMedia.title + " (" + mCallback.getInfo().getQuality() + ")");
                    } else {
                        getAppCompatActivity().getSupportActionBar().setTitle(getString(R.string.now_playing) + ": " + mMedia.title);
                    }
                } else {
                    getAppCompatActivity().getSupportActionBar().setTitle(getString(R.string.now_playing));
                }
            } else {
                getAppCompatActivity().getSupportActionBar().setTitle(getString(R.string.now_playing));
            }
            getAppCompatActivity().getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }


        mSubtitleText.setTextColor(PrefUtils.get(getActivity(), Prefs.SUBTITLE_COLOR, Color.WHITE));
        mSubtitleText.setStrokeColor(PrefUtils.get(getActivity(), Prefs.SUBTITLE_STROKE_COLOR, Color.BLACK));
        mSubtitleText.setStrokeWidth(TypedValue.COMPLEX_UNIT_DIP, PrefUtils.get(getActivity(), Prefs.SUBTITLE_STROKE_WIDTH, 2));

        mControlBar.setOnSeekBarChangeListener(mOnControlBarListener);

        getAppCompatActivity().setVolumeControlStream(AudioManager.STREAM_MUSIC);
        mExternalDisplayController = new ExternalDisplayController();
    }

    @Override
    public void onCreateOptionsMenu(Menu menu, MenuInflater inflater) {
        super.onCreateOptionsMenu(menu, inflater);

        MenuItem audioItem = menu.findItem(MENU_AUDIO_TRACK);
        if (audioItem == null) {
            audioItem = menu.add(Menu.NONE, MENU_AUDIO_TRACK, Menu.NONE, R.string.audio_track);
            audioItem.setIcon(R.drawable.ic_av_volume);
            audioItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
        }

        MenuItem externalItem = menu.findItem(MENU_EXTERNAL_DISPLAY);
        if (externalItem == null) {
            externalItem = menu.add(Menu.NONE, MENU_EXTERNAL_DISPLAY, Menu.NONE, R.string.external_display);
            externalItem.setIcon(R.drawable.ic_action_external_display);
            externalItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        }
        externalItem.setVisible(mExternalDisplayController != null
                && mExternalDisplayController.hasExternalDisplay());

        MenuItem speedItem = menu.findItem(MENU_PLAYBACK_SPEED);
        if (speedItem == null) {
            speedItem = menu.add(Menu.NONE, MENU_PLAYBACK_SPEED, Menu.NONE, R.string.playback_speed);
            speedItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        }

        MenuItem openExternalItem = menu.findItem(MENU_OPEN_EXTERNAL);
        if (openExternalItem == null) {
            openExternalItem = menu.add(Menu.NONE, MENU_OPEN_EXTERNAL, Menu.NONE,
                    R.string.open_in_external_player);
            openExternalItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        }

        MenuItem pictureInPictureItem = menu.findItem(MENU_PICTURE_IN_PICTURE);
        if (pictureInPictureItem == null) {
            pictureInPictureItem = menu.add(Menu.NONE, MENU_PICTURE_IN_PICTURE, Menu.NONE,
                    R.string.picture_in_picture);
            pictureInPictureItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        }
        pictureInPictureItem.setVisible(Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && (mExternalDisplayController == null
                || !mExternalDisplayController.isShowingExternalDisplay()));
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == MENU_AUDIO_TRACK) {
            showAudioTrackSelector();
            return true;
        }
        if (item.getItemId() == MENU_EXTERNAL_DISPLAY) {
            toggleExternalDisplay();
            return true;
        }
        if (item.getItemId() == MENU_PLAYBACK_SPEED) {
            showPlaybackSpeedSelector();
            return true;
        }
        if (item.getItemId() == MENU_PICTURE_IN_PICTURE) {
            enterPictureInPicture();
            return true;
        }
        if (item.getItemId() == MENU_OPEN_EXTERNAL) {
            openInExternalPlayer();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    public void onResume() {
        super.onResume();
        if (mExternalDisplayController != null) {
            mExternalDisplayController.start();
        }
    }

    @Override
    public void onPlaybackEndReached() {
        getVideoSurface().setKeepScreenOn(false);
        //todod:
    }

    @Override
    public void onStop() {
        // Do not dismiss the HDMI Presentation here: Home/backgrounding
        // should leave playback running on whichever display owns the video.
        super.onStop();
        //restore brightness
        if (mRestoreAutoBrightness != -1f) {
            int brightness = (int) (mRestoreAutoBrightness * 255f);
            Settings.System.putInt(getActivity().getContentResolver(),
                    Settings.System.SCREEN_BRIGHTNESS,
                    brightness);
            Settings.System.putInt(getActivity().getContentResolver(),
                    Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC);
        }
    }

    @Override
    public void onDestroyView() {
        if (mExternalDisplayController != null) {
            mExternalDisplayController.stop();
        }
        super.onDestroyView();
        mAudioManager = null;
    }

    private AppCompatActivity getAppCompatActivity() {
        return (AppCompatActivity) getActivity();
    }

    @Override
    protected SurfaceView getVideoSurface() {
        return videoSurface;
    }

    @Override
    protected boolean shouldAttachVideoSurfaceOnResume() {
        return mExternalDisplayController == null
                || !mExternalDisplayController.isShowingExternalDisplay();
    }


    public boolean onTouchEvent(MotionEvent event) {
        mGestureDetector.onTouchEvent(event);
        DisplayMetrics screen = new DisplayMetrics();
        getAppCompatActivity().getWindowManager().getDefaultDisplay().getMetrics(screen);

        if (mSurfaceYDisplayRange == 0) {
            mSurfaceYDisplayRange = Math.min(screen.widthPixels, screen.heightPixels);
        }

        float y_changed = event.getRawY() - mTouchY;
        float x_changed = event.getRawX() - mTouchX;

        // coef is the gradient's move to determine a neutral zone
        float coef = Math.abs(y_changed / x_changed);
        float xgesturesize = ((x_changed / screen.xdpi) * 2.54f);

        int[] offset = new int[2];
        videoSurface.getLocationOnScreen(offset);

        switch (event.getAction()) {
            case MotionEvent.ACTION_DOWN:
                // Audio
                mTouchY = event.getRawY();
                mVol = mAudioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
                mTouchAction = TOUCH_NONE;
                // Seek
                mTouchX = event.getRawX();
                break;

            case MotionEvent.ACTION_MOVE:
                if (coef > 2) {
                    mTouchY = event.getRawY();
                    mTouchX = event.getRawX();
                    if ((int) mTouchX > (screen.widthPixels / 2)) {
                        doVolumeTouch(y_changed);
                    }
                    if ((int) mTouchX < (screen.widthPixels / 2)) {
                        if (VersionUtils.isMarshmallow()) {
                            if (Settings.System.canWrite(getContext())) {
                                doVolumeTouch(y_changed);
                            }
                        } else {
                            doBrightnessTouch(y_changed);
                        }
                    }
                } else {
                    // Seek (Right or Left move)
                    doSeekTouch(coef, xgesturesize, false);
                }
                break;

            case MotionEvent.ACTION_UP:
                doSeekTouch(coef, xgesturesize, true);
                break;
        }
        return true;
    }


    @Override
    public void onSystemUiVisibilityChange(int visibility) {
        if ((mLastSystemUIVisibility & View.SYSTEM_UI_FLAG_HIDE_NAVIGATION) != 0 &&
                (visibility & View.SYSTEM_UI_FLAG_HIDE_NAVIGATION) == 0) {
            showOverlay();
        }

        mLastSystemUIVisibility = visibility;
    }

    private void doSeekTouch(float coef, float gesturesize, boolean seek) {
        // No seek action if coef > 0.5 and gesturesize < 1cm
        if (coef > 0.5 || Math.abs(gesturesize) < 1) {
            return;
        }

        if (mTouchAction != TOUCH_NONE && mTouchAction != TOUCH_SEEK) {
            return;
        }
        mTouchAction = TOUCH_SEEK;

        // Size of the jump, 10 minutes max (600000), with a bi-cubic progression, for a 8cm gesture
        int jump = (int) (Math.signum(gesturesize) * ((600000 * Math.pow((gesturesize / 8), 4)) + 3000));

        // Clamp only at the beginning of the media. Streaming seeks may be
        // ahead of the currently buffered range; the torrent HTTP server
        // handles the resulting byte-range request and buffers that position.
        if ((jump < 0) && ((getCurrentTime() + jump) < 0)) {
            jump = (int) -getCurrentTime();
        }

        long currentTime = getCurrentTime();
        if (seek && getDuration() > 0) {
            seek(jump);
        }

        if (getDuration() > 0) {
            showPlayerInfo(String.format("%s%s (%s)", jump >= 0 ? "+" : "", StringUtils.millisToString(jump), StringUtils.millisToString(currentTime + jump)));
        }
    }

    private void doVolumeTouch(float y_changed) {
        if (mTouchAction != TOUCH_NONE && mTouchAction != TOUCH_VOLUME)
            return;
        float delta = -((y_changed / mSurfaceYDisplayRange) * mAudioMax);
        mVol += delta;
        int vol = (int) Math.min(Math.max(mVol, 0), mAudioMax);
        if (delta != 0f) {
            setAudioVolume(vol);
        }
    }

    private void setAudioVolume(int vol) {
        mAudioManager.setStreamVolume(AudioManager.STREAM_MUSIC, vol, 0);

        /* Since android 4.3, the safe volume warning dialog is displayed only with the FLAG_SHOW_UI flag.
         * We don't want to always show the default UI volume, so show it only when volume is not set. */
        int newVol = mAudioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
        if (vol != newVol)
            mAudioManager.setStreamVolume(AudioManager.STREAM_MUSIC, vol, AudioManager.FLAG_SHOW_UI);

        mTouchAction = TOUCH_VOLUME;
        showPlayerInfo(getString(R.string.volume) + '\u00A0' + Integer.toString(vol));
    }

    @TargetApi(Build.VERSION_CODES.M)
    private void initBrightnessTouch() {
        float brightnesstemp = 0.6f;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.FROYO &&
                    Settings.System.getInt(getActivity().getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE) == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC) {
                if (VersionUtils.isMarshmallow() && Settings.System.canWrite(getActivity()))
                    Settings.System.putInt(getActivity().getContentResolver(),
                            Settings.System.SCREEN_BRIGHTNESS_MODE,
                            Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
                mRestoreAutoBrightness = android.provider.Settings.System.getInt(getActivity().getContentResolver(),
                        android.provider.Settings.System.SCREEN_BRIGHTNESS) / 255.0f;
            } else {
                brightnesstemp = android.provider.Settings.System.getInt(getActivity().getContentResolver(),
                        android.provider.Settings.System.SCREEN_BRIGHTNESS) / 255.0f;
            }
        } catch (Settings.SettingNotFoundException e) {
            e.printStackTrace();
        }
        WindowManager.LayoutParams lp = getAppCompatActivity().getWindow().getAttributes();
        lp.screenBrightness = brightnesstemp;
        getAppCompatActivity().getWindow().setAttributes(lp);
        mIsFirstBrightnessGesture = false;
    }

    private void doBrightnessTouch(float y_changed) {
        if (mTouchAction != TOUCH_NONE && mTouchAction != TOUCH_BRIGHTNESS)
            return;
        if (mIsFirstBrightnessGesture) initBrightnessTouch();
        mTouchAction = TOUCH_BRIGHTNESS;

        // Set delta : 2f is arbitrary for now, it possibly will change in the future
        float delta = -y_changed / mSurfaceYDisplayRange;

        changeBrightness(delta);
    }

    private void changeBrightness(float delta) {
        // Estimate and adjust Brightness
        WindowManager.LayoutParams lp = getAppCompatActivity().getWindow().getAttributes();
        lp.screenBrightness = Math.min(Math.max(lp.screenBrightness + delta, 0.01f), 1);
        // Set Brightness
        getAppCompatActivity().getWindow().setAttributes(lp);
        showPlayerInfo(getString(R.string.brightness) + '\u00A0' + Math.round(lp.screenBrightness * 15));
    }


    @Override
    protected void onErrorEncountered() {
        /* Encountered Error, exit player with a message */
        AlertDialog dialog = new AlertDialog.Builder(getActivity())
                .setPositiveButton(R.string.ok, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int id) {
                        getAppCompatActivity().finish();
                    }
                })
                .setTitle(R.string.encountered_error_title)
                .setMessage(R.string.encountered_error)
                .create();
        dialog.show();
    }


    @TargetApi(Build.VERSION_CODES.JELLY_BEAN)
    public void showOverlay() {
        if (!mOverlayVisible) {
            updatePlayPauseState();

            AnimUtils.fadeIn(mControlLayout);
            AnimUtils.fadeIn(mToolbar);

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN) {
                int uiOptions = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION |
                        View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
                mDecorView.setSystemUiVisibility(uiOptions);
            } else {
                getAppCompatActivity().getWindow().addFlags(WindowManager.LayoutParams.FLAG_FORCE_NOT_FULLSCREEN);
                getAppCompatActivity().getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            }

            mLastSystemShowTime = System.currentTimeMillis();
        }

        mOverlayVisible = true;
        mDisplayHandler.removeCallbacks(mOverlayHideRunnable);
        mDisplayHandler.postDelayed(mOverlayHideRunnable, FADE_OUT_OVERLAY);
    }

    @TargetApi(Build.VERSION_CODES.JELLY_BEAN)
    public void hideOverlay() {
        // Can only hide 1000 millisec after show, because navbar doesn't seem to hide otherwise.
        if (mLastSystemShowTime + 1000 < System.currentTimeMillis()) {
            AnimUtils.fadeOut(mControlLayout);
            AnimUtils.fadeOut(mToolbar);

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN) {
                int uiOptions = View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_FULLSCREEN;
                mDecorView.setSystemUiVisibility(uiOptions);
            } else {
                getAppCompatActivity().getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
                getAppCompatActivity().getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FORCE_NOT_FULLSCREEN);
            }

            mDisplayHandler.removeCallbacks(mOverlayHideRunnable);
            mOverlayVisible = false;
        }
    }

    protected void showPlayerInfo(String text) {
        mPlayerInfo.setVisibility(View.VISIBLE);
        mPlayerInfo.setText(text);
        mDisplayHandler.removeCallbacks(mInfoHideRunnable);
        mDisplayHandler.postDelayed(mInfoHideRunnable, FADE_OUT_INFO);
    }

    private void hidePlayerInfo() {
        if (mPlayerInfo.getVisibility() == View.VISIBLE) {
            Animation fadeOutAnim = AnimationUtils.loadAnimation(getActivity(), android.R.anim.fade_out);
            mPlayerInfo.startAnimation(fadeOutAnim);
        }
        mPlayerInfo.setVisibility(View.INVISIBLE);
    }

    public void updatePlayPauseState() {
        if(FragmentUtil.isNotAdded(this))
            return;

        boolean playing = isPlaying();
        if (playing) {
            mPlayButton.setImageResource(R.drawable.ic_av_pause);
            mPlayButton.setContentDescription(getString(R.string.pause));
        } else {
            mPlayButton.setImageResource(R.drawable.ic_av_play);
            mPlayButton.setContentDescription(getString(R.string.play));
        }
        updateMediaSession();
    }

    private void updateMediaSession() {
        if (getActivity() instanceof VideoPlayerActivity) {
            ((VideoPlayerActivity) getActivity()).updateMediaSession(wasPlaybackActive(),
                    getCurrentTime(), getDuration());
        }
    }

    private SeekBar.OnSeekBarChangeListener mOnControlBarListener = new SeekBar.OnSeekBarChangeListener() {
        @Override
        public void onStartTrackingTouch(SeekBar seekBar) {
            setSeeking(true);
        }

        @Override
        public void onStopTrackingTouch(SeekBar seekBar) {
            setSeeking(false);
        }

        @Override
        public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
            if (fromUser && isSeeking()) {
                setLastSubtitleCaption(null);
                setCurrentTime(progress);
                VideoPlayerFragment.this.onProgressChanged(getCurrentTime(), getDuration());
                progressSubtitleCaption();
            }
        }
    };

    @Override
    protected void onHardwareAccelerationError() {
        AlertDialog dialog = new AlertDialog.Builder(getActivity())
                .setPositiveButton(R.string.ok, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int id) {
                        disableHardwareAcceleration();
                        loadMedia();
                    }
                })
                .setNegativeButton(R.string.cancel, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int id) {
                        getAppCompatActivity().finish();
                    }
                })
                .setTitle(R.string.hardware_acceleration_error_title)
                .setMessage(R.string.hardware_acceleration_error_message)
                .create();
        if (!getAppCompatActivity().isFinishing())
            dialog.show();
    }

    private Runnable mOverlayHideRunnable = new Runnable() {
        @Override
        public void run() {
            hideOverlay();
        }
    };

    private Runnable mInfoHideRunnable = new Runnable() {
        @Override
        public void run() {
            hidePlayerInfo();
        }
    };

    @Override
    protected void showTimedCaptionText(final Caption text) {
        mDisplayHandler.post(new Runnable() {
            @Override
            public void run() {
                if (text == null) {
                    setSubtitleText("");
                    return;
                }
                SpannableStringBuilder styledString = (SpannableStringBuilder) Html.fromHtml(text.content);

                ForegroundColorSpan[] toRemoveSpans = styledString.getSpans(0, styledString.length(), ForegroundColorSpan.class);
                for (ForegroundColorSpan remove : toRemoveSpans) {
                    styledString.removeSpan(remove);
                }

                setSubtitleText(styledString);
            }
        });
    }

    private void setSubtitleText(CharSequence text) {
        if (mSubtitleText != null) {
            mSubtitleText.setText(text);
        }
        if (mExternalDisplayController != null) {
            mExternalDisplayController.setSubtitleText(text);
        }
    }

    private void setSubtitleRouting(boolean external) {
        if (mSubtitleText != null) {
            mSubtitleText.setVisibility(external ? View.INVISIBLE : View.VISIBLE);
        }
        if (mExternalDisplayController != null) {
            mExternalDisplayController.setSubtitleVisible(external);
        }
    }

    @Override
    protected void setProgressVisible(boolean visible) {
        if(mProgressIndicator.getVisibility() == View.VISIBLE && visible)
            return;

        if(mProgressIndicator.getVisibility() == View.GONE && !visible)
            return;

        mProgressIndicator.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    /**
     * Updates the overlay when the media playback progress has changed
     *
     * @param currentTime Current progress time
     * @param duration Duration of full medias
     */
    @Override
    protected void onProgressChanged(long currentTime, long duration) {
        mControlBar.setMax((int) duration);
        mControlBar.setProgress((int) currentTime);
        mControlBar.setSecondaryProgress(0); // hack to make the secondary progress appear on Android 5.0
        mControlBar.setSecondaryProgress(getStreamerProgress());

        if (getCurrentTime() >= 0)
            mCurrentTimeTextView.setText(StringUtils.millisToString(currentTime));
        if (getDuration() >= 0)
            lengthTime.setText(StringUtils.millisToString(duration));
        updateMediaSession();
    }

    @Override
    public void onStreamProgress(Torrent torrent, StreamStatus streamStatus) {
        super.onStreamProgress(torrent, streamStatus);
        mControlBar.setSecondaryProgress(getStreamerProgress());
    }

    public void enableSubsButton(boolean b) {
        mSubsButton.setVisibility(b ? View.VISIBLE : View.INVISIBLE);
    }

    protected void updateSubtitleSize(int size) {
        if (size <= 0) {
            int displayHeight = Math.max(1, getActiveVideoDisplayHeight());
            mSubtitleText.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                    Math.round(displayHeight * 0.05f));
        } else {
            mSubtitleText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, size);
        }
        if (mExternalDisplayController != null) {
            mExternalDisplayController.setSubtitleSize(size);
        }
    }

    @OnClick(R.id.play_button)
    void onPlayPauseClick() {
        togglePlayPause();
    }

    @OnClick(R.id.rewind_button)
    void onRewindClick() {
        seekBackwardClick();
    }

    @OnClick(R.id.forward_button)
    void onForwardClick() {
        seekForwardClick();
    }

    @OnClick(R.id.scale_button)
    void onScaleClick() {
        scaleClick();
    }

    @OnClick(R.id.stop_button)
    void onStopPlaybackClick() {
        if (getActivity() instanceof VideoPlayerActivity) {
            ((VideoPlayerActivity) getActivity()).stopPlayback();
        }
    }

    @OnClick(R.id.subs_button)
    void onSubsClick() {
        subsClick();
    }


    private void showAudioTrackSelector() {
        MediaPlayer.TrackDescription[] tracks = getAudioTracks();
        if (tracks == null || tracks.length == 0) {
            showPlayerInfo(getString(R.string.no_audio_tracks));
            return;
        }

        String[] names = new String[tracks.length];
        int selected = 0;
        int selectedTrack = getSelectedAudioTrack();
        for (int i = 0; i < tracks.length; i++) {
            names[i] = tracks[i].name == null || tracks[i].name.length() == 0
                    ? getString(R.string.audio_track_number, i + 1)
                    : tracks[i].name;
            if (tracks[i].id == selectedTrack) {
                selected = i;
            }
        }

        StringArraySelectorDialogFragment.showSingleChoice(
                getChildFragmentManager(), R.string.audio_track, names, selected,
                new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int position) {
                        if (position >= 0 && position < tracks.length
                                && selectAudioTrack(tracks[position].id)) {
                            showPlayerInfo(names[position]);
                        }
                        dialog.dismiss();
                    }
                });
    }

    private void showPlaybackSpeedSelector() {
        final String[] labels = new String[PLAYBACK_SPEEDS.length];
        int selected = 0;
        float currentRate = getPlaybackRate();
        float bestDistance = Float.MAX_VALUE;
        for (int i = 0; i < PLAYBACK_SPEEDS.length; i++) {
            labels[i] = String.format(LocaleUtils.getCurrent(), "%.2gx", PLAYBACK_SPEEDS[i])
                    .replace(".00x", "x").replace("0x", "x");
            float distance = Math.abs(currentRate - PLAYBACK_SPEEDS[i]);
            if (distance < bestDistance) {
                bestDistance = distance;
                selected = i;
            }
        }
        StringArraySelectorDialogFragment.showSingleChoice(
                getChildFragmentManager(), R.string.playback_speed, labels, selected,
                new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int position) {
                        if (position >= 0 && position < PLAYBACK_SPEEDS.length
                                && setPlaybackRate(PLAYBACK_SPEEDS[position])) {
                            showPlayerInfo(labels[position]);
                        }
                        dialog.dismiss();
                    }
                });
    }

    private void openInExternalPlayer() {
        if (mCallback == null || mCallback.getInfo() == null) {
            showPlayerInfo(getString(R.string.no_external_player));
            return;
        }
        String location = mCallback.getInfo().getVideoLocation();
        // Manual handoff follows the exact player configured in Preferences;
        // VLC is no longer silently preferred over that explicit choice.
        android.content.Intent externalIntent = DefaultPlayer.createIntent(mCallback.getInfo(), location);
        if (externalIntent != null) {
            externalIntent.putExtra("from_start", false);
            externalIntent.putExtra("position", getCurrentTime());
        }
        if (DefaultPlayer.start(externalIntent)) {
            pause();
        } else {
            showPlayerInfo(getString(R.string.no_external_player));
        }
    }

    @TargetApi(Build.VERSION_CODES.O)
    private void enterPictureInPicture() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && (mExternalDisplayController == null
                || !mExternalDisplayController.isShowingExternalDisplay())) {
            getAppCompatActivity().enterPictureInPictureMode();
        }
    }

    /** Called by the Activity so playback remains running while controls are hidden in PiP. */
    public void setPictureInPictureMode(boolean inPictureInPictureMode) {
        if (mControlLayout == null || mToolbar == null) {
            return;
        }
        if (inPictureInPictureMode) {
            mDisplayHandler.removeCallbacks(mOverlayHideRunnable);
            mControlLayout.setVisibility(View.GONE);
            mToolbar.setVisibility(View.GONE);
            mOverlayVisible = false;
        } else {
            showOverlay();
        }
    }

    private void toggleExternalDisplay() {
        if (mExternalDisplayController == null || !mExternalDisplayController.toggle()) {
            showPlayerInfo(getString(R.string.no_external_display));
        } else if (mExternalDisplayController.isShowingExternalDisplay()) {
            showPlayerInfo(getString(R.string.external_display_active));
        } else {
            showPlayerInfo(getString(R.string.external_display_primary));
        }
    }

    private void updatePlayerMenu() {
        if (isAdded() && getActivity() != null) {
            getActivity().invalidateOptionsMenu();
        }
    }


    public void startBeamPlayerActivity(){
        BeamPlayerActivity.startActivity(getActivity(), mCallback.getInfo(), getCurrentTime());
    }

    /** VLC-style secondary-display output using a Presentation-owned SurfaceView. */
    private final class ExternalDisplayController implements DisplayManager.DisplayListener {
        private final DisplayManager displayManager;
        private ExternalVideoPresentation presentation;
        private boolean started;
        private boolean switching;

        private ExternalDisplayController() {
            displayManager = (DisplayManager) getActivity().getSystemService(Context.DISPLAY_SERVICE);
        }

        private void start() {
            if (started || displayManager == null) {
                return;
            }
            started = true;
            displayManager.registerDisplayListener(this, new Handler(Looper.getMainLooper()));
            // Preserve the previous behavior when the activity starts on the
            // tablet. If Android launched the activity on the TV, its primary
            // surface is already there and must not be moved again.
            if (isActivityOnDefaultDisplay() && hasExternalDisplay()) {
                moveToExternalDisplay();
            } else {
                updatePlayerMenu();
            }
        }

        private void stop() {
            if (!started) {
                return;
            }
            started = false;
            displayManager.unregisterDisplayListener(this);
            dismissPresentation(false);
            updatePlayerMenu();
        }

        private boolean hasExternalDisplay() {
            return displayManager != null && findExternalDisplay() != null;
        }

        private boolean isActivityOnDefaultDisplay() {
            return getActivityDisplayId() == Display.DEFAULT_DISPLAY;
        }

        private int getActivityDisplayId() {
            if (getActivity() == null || getActivity().getWindow() == null
                    || getActivity().getWindow().getDecorView().getDisplay() == null) {
                return Display.DEFAULT_DISPLAY;
            }
            return getActivity().getWindow().getDecorView().getDisplay().getDisplayId();
        }

        private boolean isShowingExternalDisplay() {
            return presentation != null;
        }

        private void setSubtitleText(CharSequence text) {
            if (presentation != null) {
                presentation.setSubtitleText(text);
            }
        }

        private void setSubtitleVisible(boolean visible) {
            if (presentation != null) {
                presentation.setSubtitleVisible(visible);
            }
        }

        private void setSubtitleSize(int size) {
            if (presentation != null) {
                presentation.setSubtitleSize(size);
            }
        }

        private boolean stopForSurfaceTransition() {
            boolean resumePlayback = wasPlaybackActive();
            try {
                // Rebinding a MediaCodec-backed LibVLC vout while it is
                // playing/buffering can leave the next SurfaceView black.
                // Stop the decoder first, then reopen the same Media on the
                // new display and restore its exact position.
                stopVideoForSurfaceTransition();
            } catch (IllegalStateException ignored) {
                return false;
            }
            return resumePlayback;
        }

        private int configuredSubtitleSize() {
            int size = PrefUtils.get(getActivity(), Prefs.SUBTITLE_SIZE, 16);
            return PrefUtils.get(getActivity(), Prefs.SUBTITLE_SIZE_AUTO, false) ? -1 : size;
        }

        private boolean toggle() {
            if (!started || switching) {
                return false;
            }
            if (presentation != null) {
                dismissPresentation(true);
                return true;
            }
            if (!hasExternalDisplay()) {
                updatePlayerMenu();
                return false;
            }
            moveToExternalDisplay();
            return presentation != null;
        }

        private Display findExternalDisplay() {
            // Some Xiaomi/USB-C HDMI paths do not advertise the presentation
            // category even though Android exposes a real secondary display.
            // Use the display other than the one currently hosting the
            // activity, so starting on the TV can also move back to the tablet.
            int activityDisplayId = getActivityDisplayId();
            Display[] displays = displayManager.getDisplays();
            for (Display display : displays) {
                if (display.getDisplayId() != activityDisplayId
                        && (Build.VERSION.SDK_INT < Build.VERSION_CODES.KITKAT_WATCH
                        || display.getState() != Display.STATE_OFF)) {
                    return display;
                }
            }
            return null;
        }

        private void moveToExternalDisplay() {
            if (switching) {
                return;
            }
            switching = true;
            Display display = findExternalDisplay();
            if (display == null) {
                dismissPresentation(true);
                switching = false;
                updatePlayerMenu();
                return;
            }
            if (presentation != null && presentation.getDisplay().getDisplayId() == display.getDisplayId()) {
                switching = false;
                return;
            }

            final long playbackPosition = getCurrentTime();
            final boolean resumePlayback = stopForSurfaceTransition();
            dismissPresentation(false);
            // Detach and clear the tablet surface before the Presentation
            // receives the decoder, otherwise Android may retain its last
            // video buffer as a ghost frame.
            detachVideoSurface();
            clearVideoSurface(videoSurface);
            try {
                final ExternalVideoPresentation newPresentation = new ExternalVideoPresentation(getActivity(), display);
                newPresentation.show();
                presentation = newPresentation;
                newPresentation.setSubtitleText(mSubtitleText == null ? "" : mSubtitleText.getText());
                newPresentation.setSubtitleSize(configuredSubtitleSize());
                newPresentation.setSubtitleVisible(true);
                setSubtitleRouting(true);
                newPresentation.getWindow().setLayout(display.getWidth(), display.getHeight());

                final SurfaceHolder holder = newPresentation.videoSurface.getHolder();
                final boolean[] surfaceAttached = new boolean[]{false};
                final Runnable fallbackToPrimary = new Runnable() {
                    @Override
                    public void run() {
                        if (surfaceAttached[0] || presentation != newPresentation || !started) {
                            return;
                        }
                        // A valid Presentation surface never arrived. Do not
                        // leave a stopped decoder or a permanently disabled
                        // display switch behind; restore the known primary vout.
                        newPresentation.dismiss();
                        presentation = null;
                        setSubtitleRouting(false);
                        attachVideoSurface(videoSurface, playbackPosition, false, new Runnable() {
                            @Override
                            public void run() {
                                reloadMediaForOutputRoute(playbackPosition, resumePlayback,
                                        false, new Runnable() {
                                            @Override
                                            public void run() {
                                                switching = false;
                                            }
                                        });
                            }
                        });
                    }
                };
                final Runnable transitionReady = new Runnable() {
                    @Override
                    public void run() {
                        mDisplayHandler.removeCallbacks(fallbackToPrimary);
                        switching = false;
                    }
                };
                holder.addCallback(new SurfaceHolder.Callback() {

                    private void attachIfReady() {
                        if (!surfaceAttached[0] && presentation == newPresentation && started
                                && holder.getSurface() != null && holder.getSurface().isValid()) {
                            surfaceAttached[0] = true;
                            attachVideoSurface(newPresentation.videoSurface, playbackPosition,
                                    false, new Runnable() {
                                        @Override
                                        public void run() {
                                            reloadMediaForOutputRoute(playbackPosition,
                                                    resumePlayback, true, transitionReady);
                                        }
                                    });
                        }
                    }

                    @Override
                    public void surfaceCreated(SurfaceHolder surfaceHolder) {
                        attachIfReady();
                    }

                    @Override
                    public void surfaceChanged(SurfaceHolder surfaceHolder, int format, int width, int height) {
                        attachIfReady();
                        if (surfaceAttached[0] && presentation == newPresentation && width > 1 && height > 1) {
                            changeSurfaceSize(false);
                        }
                    }

                    @Override
                    public void surfaceDestroyed(SurfaceHolder surfaceHolder) {
                        if (surfaceAttached[0] && presentation == newPresentation) {
                            surfaceAttached[0] = false;
                            detachVideoSurface();
                        }
                    }
                });
                newPresentation.videoSurface.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!surfaceAttached[0] && holder.getSurface() != null && holder.getSurface().isValid()
                                && presentation == newPresentation && started) {
                            surfaceAttached[0] = true;
                            attachVideoSurface(newPresentation.videoSurface, playbackPosition,
                                    false, new Runnable() {
                                        @Override
                                        public void run() {
                                            reloadMediaForOutputRoute(playbackPosition,
                                                    resumePlayback, true, transitionReady);
                                        }
                                    });
                        }
                    }
                });
                // Surface callbacks are asynchronous and some HDMI stacks can
                // fail to deliver them. Recover rather than leaving the player
                // stopped on a black screen.
                mDisplayHandler.postDelayed(fallbackToPrimary, 2000L);
            } catch (WindowManager.InvalidDisplayException e) {
                presentation = null;
                setSubtitleRouting(false);
                attachVideoSurface(videoSurface, playbackPosition, false,
                        new Runnable() {
                            @Override
                            public void run() {
                                reloadMediaForOutputRoute(playbackPosition, resumePlayback,
                                        false, new Runnable() {
                                            @Override
                                            public void run() {
                                                switching = false;
                                            }
                                        });
                            }
                        });
            }
            updatePlayerMenu();
        }

        private void dismissPresentation(boolean restorePrimary) {
            long playbackPosition = getCurrentTime();
            boolean resumePlayback = restorePrimary && stopForSurfaceTransition();
            if (presentation != null) {
                SurfaceView oldSurface = presentation.videoSurface;
                detachVideoSurface();
                clearVideoSurface(oldSurface);
                presentation.dismiss();
                presentation = null;
            }
            if (restorePrimary && started) {
                attachVideoSurface(videoSurface, playbackPosition, false,
                        new Runnable() {
                            @Override
                            public void run() {
                                reloadMediaForOutputRoute(playbackPosition, resumePlayback,
                                        false, new Runnable() {
                                            @Override
                                            public void run() {
                                                switching = false;
                                            }
                                        });
                            }
                        });
            } else {
                switching = false;
            }
            setSubtitleRouting(false);
            updatePlayerMenu();
        }

        @Override
        public void onDisplayAdded(int displayId) {
            if (presentation == null && started) {
                moveToExternalDisplay();
            } else {
                updatePlayerMenu();
            }
        }

        @Override
        public void onDisplayRemoved(int displayId) {
            if (presentation != null) {
                moveToExternalDisplay();
            } else {
                updatePlayerMenu();
            }
        }

        @Override
        public void onDisplayChanged(int displayId) {
            if (presentation != null && presentation.getDisplay().getDisplayId() == displayId) {
                presentation.getWindow().setLayout(presentation.getDisplay().getWidth(), presentation.getDisplay().getHeight());
                presentation.setSubtitleSize(configuredSubtitleSize());
                presentation.videoSurface.post(new Runnable() {
                    @Override
                    public void run() {
                        changeSurfaceSize(false);
                    }
                });
            }
            updatePlayerMenu();
        }
    }

    private static final class ExternalVideoPresentation extends Presentation {
        private SurfaceView videoSurface;
        private StrokedRobotoTextView subtitleText;

        private ExternalVideoPresentation(Context context, Display display) {
            super(context, display);
        }

        @Override
        protected void onCreate(Bundle savedInstanceState) {
            super.onCreate(savedInstanceState);

            FrameLayout content = new FrameLayout(getContext());
            videoSurface = new SurfaceView(getContext());
            videoSurface.setLayoutParams(new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            content.addView(videoSurface);

            subtitleText = new StrokedRobotoTextView(getContext());
            FrameLayout.LayoutParams subtitleParams = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            int margin = getResources().getDimensionPixelSize(R.dimen.player_subtitles_margin);
            subtitleParams.setMargins(margin, 0, margin, margin);
            subtitleText.setLayoutParams(subtitleParams);
            subtitleText.setGravity(Gravity.CENTER_HORIZONTAL);
            subtitleText.setTextColor(PrefUtils.get(getContext(), Prefs.SUBTITLE_COLOR, Color.WHITE));
            subtitleText.setStrokeColor(PrefUtils.get(getContext(), Prefs.SUBTITLE_STROKE_COLOR, Color.BLACK));
            subtitleText.setStrokeWidth(TypedValue.COMPLEX_UNIT_DIP,
                    PrefUtils.get(getContext(), Prefs.SUBTITLE_STROKE_WIDTH, 2));
            subtitleText.setVisibility(View.INVISIBLE);
            content.addView(subtitleText);

            setContentView(content);
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }

        private void setSubtitleText(CharSequence text) {
            if (subtitleText != null) {
                subtitleText.setText(text == null ? "" : text);
            }
        }

        private void setSubtitleVisible(boolean visible) {
            if (subtitleText != null) {
                subtitleText.setVisibility(visible ? View.VISIBLE : View.INVISIBLE);
            }
        }

        private void setSubtitleSize(int size) {
            if (subtitleText == null) {
                return;
            }
            if (size <= 0) {
                int displayHeight = videoSurface.getHeight();
                if (displayHeight <= 1) {
                    // The Presentation has not been measured yet. Defer the
                    // auto-size instead of using the tablet's display metrics.
                    videoSurface.post(new Runnable() {
                        @Override
                        public void run() {
                            setSubtitleSize(-1);
                        }
                    });
                    return;
                }
                subtitleText.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                        Math.round(displayHeight * 0.05f));
            } else {
                subtitleText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, size);
            }
        }
    }

}
