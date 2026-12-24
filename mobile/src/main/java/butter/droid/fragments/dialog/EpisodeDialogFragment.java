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

package butter.droid.fragments.dialog;

import android.annotation.TargetApi;
import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.os.Build;
import android.os.Bundle;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.DialogFragment;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.ContextThemeWrapper;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import com.squareup.picasso.Picasso;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.Locale;
import java.util.Map;

import javax.inject.Inject;

import butter.droid.MobileButterApplication;
import butter.droid.R;
import butter.droid.activities.MediaDetailActivity;
import butter.droid.base.content.preferences.Prefs;
import butter.droid.base.manager.provider.ProviderManager;
import butter.droid.base.providers.media.MediaProvider;
import butter.droid.base.providers.media.TVProvider;
import butter.droid.base.providers.media.models.Episode;
import butter.droid.base.providers.media.models.Media;
import butter.droid.base.providers.media.models.Show;
import butter.droid.base.providers.subs.SubsProvider;
import butter.droid.base.torrent.DownloadItem;
import butter.droid.base.torrent.Magnet;
import butter.droid.base.torrent.StreamInfo;
import butter.droid.base.utils.FragmentUtil;
import butter.droid.base.utils.LocaleUtils;
import butter.droid.base.utils.PixelUtils;
import butter.droid.base.utils.PrefUtils;
import butter.droid.base.utils.StringUtils;
import butter.droid.base.utils.ThreadUtils;
import butter.droid.base.utils.VersionUtils;
import butter.droid.widget.BottomSheetScrollView;
import butter.droid.widget.OptionSelector;
import butterknife.BindView;
import butterknife.ButterKnife;
import butterknife.OnClick;

public class EpisodeDialogFragment extends DialogFragment {

    @Inject
    ProviderManager providerManager;

    public static final String EXTRA_EPISODE = "episode";
    public static final String EXTRA_SHOW = "show";

    private static final int ANIM_SPEED = 200;

    private Integer mThreshold = 0, mBottom = 0;
    private Activity mActivity;
    private boolean mTouching = false, mOpened = false;
    private String mSelectedSubtitleLanguage, mSelectedQuality;
    private Episode mEpisode;
    private Show mShow;
    private Magnet mMagnet;
    private Media.Torrent mSelectedTorrent;
    private final ArrayList<StreamChoice> mAllStreams = new ArrayList<>();
    private boolean mQualityFilterTouched;

    @BindView(R.id.scrollview)
    BottomSheetScrollView mScrollView;
    @BindView(R.id.placeholder)
    View mPlaceholder;
    @BindView(R.id.play_button)
    ImageButton mPlayButton;
    @BindView(R.id.header_image)
    ImageView mHeaderImage;
    @BindView(R.id.info)
    TextView mInfo;
    @BindView(R.id.title)
    TextView mTitle;
    @BindView(R.id.aired)
    TextView mAired;
    @BindView(R.id.synopsis)
    TextView mSynopsis;
    @BindView(R.id.subtitles)
    OptionSelector mSubtitles;
    @BindView(R.id.stream_quality_filter)
    Spinner mStreamQualityFilter;
    @BindView(R.id.stream_size_label)
    TextView mStreamSizeLabel;
    @BindView(R.id.stream_size_filter)
    SeekBar mStreamSizeFilter;
    @BindView(R.id.stream_list)
    LinearLayout mStreamList;
    @BindView(R.id.magnet)
    @Nullable
    ImageButton mOpenMagnet;

    public static EpisodeDialogFragment newInstance(Show show, Episode episode) {
        EpisodeDialogFragment frag = new EpisodeDialogFragment();
        Bundle args = new Bundle();
        args.putParcelable(EXTRA_SHOW, show);
        args.putParcelable(EXTRA_EPISODE, episode);
        frag.setArguments(args);
        return frag;
    }

    @TargetApi(Build.VERSION_CODES.JELLY_BEAN)
    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View v = LayoutInflater.from(new ContextThemeWrapper(getActivity(), R.style.Theme_Butter)).inflate(R.layout.fragment_dialog_episode, container, false);
        ButterKnife.bind(this, v);
        mStreamSizeFilter.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                updateStreamSizeLabel(progress);
                if (!fromUser) {
                    renderStreams();
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                PrefUtils.save(mActivity, Prefs.STREAM_MAX_SIZE_GB, seekBar.getProgress());
                renderStreams();
            }
        });
        mStreamSizeFilter.setProgress(Math.min(mStreamSizeFilter.getMax(), Math.max(0,
                PrefUtils.get(mActivity, Prefs.STREAM_MAX_SIZE_GB, 0))));

        if (!VersionUtils.isJellyBean()) {
            mPlayButton.setBackground(PixelUtils.changeDrawableColor(mPlayButton.getContext(), R.drawable.play_button_circle, mShow.color));
        } else {
            mPlayButton.setBackground(PixelUtils.changeDrawableColor(mPlayButton.getContext(), R.drawable.play_button_circle, mShow.color));
        }

        LinearLayout.LayoutParams layoutParams = (LinearLayout.LayoutParams) mPlaceholder.getLayoutParams();
        layoutParams.height = PixelUtils.getScreenHeight(mActivity);
        mPlaceholder.setLayoutParams(layoutParams);

        return v;
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);


        MobileButterApplication.getAppContext()
                .getComponent()
                .inject(this);
        setStyle(STYLE_NO_FRAME, R.style.Theme_Dialog_Episode);
        setCancelable(false);

        mActivity = getActivity();
        mThreshold = PixelUtils.getPixelsFromDp(mActivity, 220);
        mBottom = PixelUtils.getPixelsFromDp(mActivity, 33);
        mShow = getArguments().getParcelable(EXTRA_SHOW);
        mEpisode = getArguments().getParcelable(EXTRA_EPISODE);
    }

    @NonNull
    @Override
    public Dialog onCreateDialog(Bundle savedInstanceState) {
        Dialog dialog = super.onCreateDialog(savedInstanceState);
        dialog.setOnKeyListener(new DialogInterface.OnKeyListener() {
            @Override
            public boolean onKey(DialogInterface dialog, int keyCode, KeyEvent event) {
                if (keyCode == KeyEvent.KEYCODE_BACK) {
                    smoothDismiss();
                }
                return true;
            }
        });
        return dialog;
    }

    public void smoothDismiss() {
        mOpened = false;

        if (mScrollView.getScrollY() <= mBottom) {
            dismiss();
            return;
        }

        mScrollView.animateScrollTo(0, ANIM_SPEED);
        mScrollView.postDelayed(new Runnable() {
            @Override
            public void run() {
                try {
                    dismiss();
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
        }, ANIM_SPEED);
    }

    @Override
    public void onDismiss(DialogInterface dialog) {
        super.onDismiss(dialog);
        MediaProvider showProvider = providerManager.getMediaProvider(ProviderManager.PROVIDER_TYPE_SHOW);
        if (showProvider != null) {
            showProvider.cancel();
        }
        if (providerManager.hasCurrentSubsProvider()) {
            providerManager.getCurrentSubsProvider().cancel();
        }
    }

    @Override
    public void onViewCreated(View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        mScrollView.postDelayed(new Runnable() {
            @Override
            public void run() {
                //mMaxHeight = PixelUtils.getScreenHeight(mActivity) - PixelUtils.getPixelsFromDp(mActivity, 50);
                int screenHeight = PixelUtils.getScreenHeight(mActivity);
                int scroll = (screenHeight / 3) * 2;
                mScrollView.animateScrollTo(scroll, ANIM_SPEED);
                mScrollView.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        mOpened = true;
                    }
                }, ANIM_SPEED);
            }
        }, 250);
    }

    @Override
    public void onActivityCreated(Bundle savedInstanceState) {
        super.onActivityCreated(savedInstanceState);

        if (!TextUtils.isEmpty(mEpisode.title)) {
            mTitle.setText(mEpisode.title);
            mHeaderImage.setContentDescription(mEpisode.title);
        } else {
            mTitle.setText(R.string.no_title_available);
            mHeaderImage.setContentDescription(getString(R.string.no_title_available));
        }

        mAired.setVisibility(mEpisode.aired > 0 ? View.VISIBLE : View.GONE);
        Date airedDate = new Date((long) mEpisode.aired * 1000);
        mAired.setText(String.format(getString(R.string.aired), new SimpleDateFormat("MMMM dd, yyyy", LocaleUtils.getCurrent()).format(airedDate)));

        if (!TextUtils.isEmpty(mEpisode.overview))
            mSynopsis.setText(mEpisode.overview);
        else
            mSynopsis.setText(R.string.no_synopsis_available);

        String seasonStr = Integer.toString(mEpisode.season);
        if (seasonStr.length() < 2) seasonStr = "0" + seasonStr;
        String episodeStr = Integer.toString(mEpisode.episode);
        if (episodeStr.length() < 2) episodeStr = "0" + episodeStr;

        mInfo.setText("S" + seasonStr + "E" + episodeStr);

        mSubtitles.setFragmentManager(getFragmentManager());
        mSubtitles.setTitle(R.string.subtitles);

        refreshStreamChoices();
        if (mAllStreams.isEmpty()) {
            loadEpisodeStreams();
        } else {
            setupQualityFilter();
            renderStreams();
        }

        mSubtitles.setText(R.string.loading_subs);
        mSubtitles.setClickable(false);
        if (providerManager.hasCurrentSubsProvider()) {
            providerManager.getCurrentSubsProvider().getList(mEpisode, new SubsProvider.Callback() {
                @Override
                public void onSuccess(final Map<String, String> subtitles) {
                    ThreadUtils.runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (FragmentUtil.isNotAdded(EpisodeDialogFragment.this) || mSubtitles == null) {
                                return;
                            }
                            if (subtitles == null || subtitles.isEmpty()) {
                                mSubtitles.setText(R.string.no_subs_available);
                                mSubtitles.setClickable(false);
                                return;
                            }
                            mEpisode.subtitles = subtitles;
                            String[] languages = subtitles.keySet().toArray(new String[subtitles.size()]);
                            Arrays.sort(languages);
                            final String[] adapterLanguages = new String[languages.length + 1];
                            adapterLanguages[0] = "no-subs";
                            System.arraycopy(languages, 0, adapterLanguages, 1, languages.length);

                            String[] readableNames = new String[adapterLanguages.length];
                            for (int i = 0; i < readableNames.length; i++) {
                                String language = adapterLanguages[i];
                                if (language.equals("no-subs")) {
                                    readableNames[i] = getString(R.string.no_subs);
                                } else {
                                    Locale locale = LocaleUtils.toLocale(language);
                                    readableNames[i] = locale.getDisplayName(locale);
                                }
                            }
                            mSubtitles.setListener(new OptionSelector.SelectorListener() {
                                @Override
                                public void onSelectionChanged(int position, String value) {
                                    if (position >= 0 && position < adapterLanguages.length) {
                                        onSubtitleLanguageSelected(adapterLanguages[position]);
                                    }
                                }
                            });
                            mSubtitles.setData(readableNames);
                            mSubtitles.setClickable(true);

                            String defaultSubtitle = PrefUtils.get(mSubtitles.getContext(),
                                    Prefs.SUBTITLE_DEFAULT, "en");
                            if (subtitles.containsKey(defaultSubtitle)) {
                                onSubtitleLanguageSelected(defaultSubtitle);
                                mSubtitles.setDefault(Arrays.asList(adapterLanguages).indexOf(defaultSubtitle));
                            } else {
                                onSubtitleLanguageSelected("no-subs");
                                mSubtitles.setDefault(Arrays.asList(adapterLanguages).indexOf("no-subs"));
                            }
                        }
                    });
                }

                @Override
                public void onFailure(Exception e) {
                    ThreadUtils.runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (!FragmentUtil.isNotAdded(EpisodeDialogFragment.this) && mSubtitles != null) {
                                mSubtitles.setData(new String[0]);
                                mSubtitles.setClickable(true);
                            }
                        }
                    });
                }
            });
        } else {
            mSubtitles.setText(R.string.no_subs_available);
        }

        mScrollView.setListener(new BottomSheetScrollView.Listener() {
            @Override
            public void onScroll(int scrollY, BottomSheetScrollView.Direction direction) {
            }

            @Override
            public void onTouch(boolean touching) {
                mTouching = touching;
                int scrollY = mScrollView.getScrollY();
                if (!mTouching && mOpened && scrollY <= mThreshold) {
                    smoothDismiss();
                }
            }

            @Override
            public void onScrollStart() {
            }

            @Override
            public void onScrollEnd() {
                if (!mTouching && mOpened && mScrollView.getScrollY() <= mThreshold) {
                    smoothDismiss();
                }
            }
        });

        Picasso.get().load(mEpisode.headerImage).into(mHeaderImage);
    }

    @Override
    public void onAttach(Context activity) {
        super.onAttach(activity);
    }

    private void refreshStreamChoices() {
        mAllStreams.clear();
        for (Map.Entry<String, Media.Torrent> entry : mEpisode.torrents.entrySet()) {
            if (entry.getValue() != null) {
                mAllStreams.add(new StreamChoice(entry.getKey(), entry.getValue()));
            }
        }
    }

    private void loadEpisodeStreams() {
        MediaProvider provider = providerManager.getMediaProvider(ProviderManager.PROVIDER_TYPE_SHOW);
        if (!(provider instanceof TVProvider)) {
            setupQualityFilter();
            renderStreams();
            return;
        }

        mPlayButton.setEnabled(false);
        mStreamQualityFilter.setEnabled(false);
        mStreamSizeFilter.setEnabled(false);
        mStreamList.removeAllViews();
        TextView loading = new TextView(mActivity);
        loading.setText(R.string.loading);
        loading.setTextColor(getResources().getColor(R.color.secondary_text_color));
        loading.setPadding(0, dp(16), 0, dp(16));
        mStreamList.addView(loading);

        ((TVProvider) provider).getEpisodeStreams(mShow, mEpisode,
                new TVProvider.EpisodeStreamsCallback() {
                    @Override
                    public void onSuccess(Map<String, Media.Torrent> streams) {
                        updateEpisodeStreams();
                    }

                    @Override
                    public void onFailure(Exception e) {
                        updateEpisodeStreams();
                    }
                });
    }

    private void updateEpisodeStreams() {
        ThreadUtils.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (FragmentUtil.isNotAdded(EpisodeDialogFragment.this)) {
                    return;
                }
                mStreamQualityFilter.setEnabled(true);
                mStreamSizeFilter.setEnabled(true);
                refreshStreamChoices();
                setupQualityFilter();
                renderStreams();
            }
        });
    }

    private void setupQualityFilter() {
        final ArrayList<String> qualities = new ArrayList<>();
        qualities.add(getString(R.string.stream_quality_all));
        for (StreamChoice choice : mAllStreams) {
            String quality = TextUtils.isEmpty(choice.torrent.getQuality())
                    ? choice.key : choice.torrent.getQuality();
            if (!qualities.contains(quality)) {
                qualities.add(quality);
            }
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<>(mActivity,
                android.R.layout.simple_spinner_item, qualities);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        String preferredQuality = PrefUtils.get(mActivity, Prefs.STREAM_QUALITY_FILTER, "");
        int preferredPosition = qualities.indexOf(preferredQuality);
        mStreamQualityFilter.setAdapter(adapter);
        mStreamQualityFilter.setSelection(preferredPosition >= 0 ? preferredPosition : 0);
        mQualityFilterTouched = false;
        mStreamQualityFilter.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View view, android.view.MotionEvent event) {
                if (event.getAction() == android.view.MotionEvent.ACTION_DOWN) {
                    mQualityFilterTouched = true;
                }
                return false;
            }
        });
        mStreamQualityFilter.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                if (mQualityFilterTouched && position >= 0) {
                    String selected = qualities.get(position);
                    PrefUtils.save(mActivity, Prefs.STREAM_QUALITY_FILTER,
                            getString(R.string.stream_quality_all).equals(selected) ? "" : selected);
                    mQualityFilterTouched = false;
                }
                renderStreams();
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) {
                renderStreams();
            }
        });
    }

    private void renderStreams() {
        if (mStreamList == null || mStreamSizeFilter == null) {
            return;
        }
        if (mAllStreams.isEmpty()) {
            mSelectedQuality = null;
            mSelectedTorrent = null;
            mStreamList.removeAllViews();
            TextView empty = new TextView(mActivity);
            empty.setText(R.string.no_streams_available);
            empty.setTextColor(getResources().getColor(R.color.secondary_text_color));
            empty.setPadding(0, dp(16), 0, dp(16));
            mStreamList.addView(empty);
            mPlayButton.setEnabled(false);
            mPlayButton.setVisibility(View.GONE);
            if (mOpenMagnet != null) {
                mOpenMagnet.setVisibility(View.GONE);
            }
            return;
        }
        mPlayButton.setEnabled(true);
        mPlayButton.setVisibility(View.VISIBLE);

        String selectedQuality = null;
        if (mStreamQualityFilter.getSelectedItem() != null) {
            selectedQuality = mStreamQualityFilter.getSelectedItem().toString();
        }

        int maxGb = mStreamSizeFilter.getProgress();
        updateStreamSizeLabel(maxGb);
        final long maxBytes = maxGb == 0 ? Long.MAX_VALUE : maxGb * 1024L * 1024L * 1024L;
        ArrayList<StreamChoice> visible = new ArrayList<>();
        for (StreamChoice choice : mAllStreams) {
            long size = choice.torrent.getSizeBytes();
            String quality = TextUtils.isEmpty(choice.torrent.getQuality())
                    ? choice.key : choice.torrent.getQuality();
            boolean qualityMatches = selectedQuality == null
                    || getString(R.string.stream_quality_all).equals(selectedQuality)
                    || selectedQuality.equals(quality);
            if (qualityMatches && (size == 0L || size <= maxBytes)) {
                visible.add(choice);
            }
        }
        Collections.sort(visible, new Comparator<StreamChoice>() {
            @Override
            public int compare(StreamChoice lhs, StreamChoice rhs) {
                int seedCompare = Integer.compare(value(lhs.torrent.getSeeds()), value(rhs.torrent.getSeeds()));
                if (seedCompare != 0) {
                    return -seedCompare;
                }
                return Long.compare(rhs.torrent.getSizeBytes(), lhs.torrent.getSizeBytes());
            }
        });

        mStreamList.removeAllViews();
        if (visible.isEmpty()) {
            TextView empty = new TextView(mActivity);
            empty.setText(R.string.stream_no_matches);
            empty.setTextColor(getResources().getColor(R.color.secondary_text_color));
            empty.setPadding(0, dp(16), 0, dp(16));
            mStreamList.addView(empty);
            return;
        }

        boolean selectedVisible = false;
        for (StreamChoice choice : visible) {
            if (choice.key.equals(mSelectedQuality)) {
                selectedVisible = true;
                break;
            }
        }
        if (!selectedVisible) {
            selectStream(visible.get(0));
        }

        for (final StreamChoice choice : visible) {
            LinearLayout row = new LinearLayout(mActivity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(10), dp(4), dp(10));
            row.setClickable(true);
            TypedValue background = new TypedValue();
            mActivity.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, background, true);
            row.setBackgroundResource(background.resourceId);
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    playStreamChoice(choice);
                }
            });

            LinearLayout streamDetails = new LinearLayout(mActivity);
            streamDetails.setOrientation(LinearLayout.VERTICAL);

            TextView title = new TextView(mActivity);
            title.setText(streamTitle(choice.torrent));
            title.setTextColor(getResources().getColor(R.color.text_color));
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            title.setMaxLines(3);
            streamDetails.addView(title, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            TextView metadata = new TextView(mActivity);
            metadata.setText(streamMetadata(choice.torrent));
            metadata.setTextColor(getResources().getColor(R.color.secondary_text_color));
            metadata.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            metadata.setSingleLine(true);
            metadata.setEllipsize(TextUtils.TruncateAt.END);
            streamDetails.addView(metadata, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            LinearLayout.LayoutParams detailsParams = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            detailsParams.setMarginEnd(dp(8));
            row.addView(streamDetails, detailsParams);

            ImageButton download = new ImageButton(mActivity);
            download.setImageResource(R.drawable.ic_action_download);
            download.setBackgroundResource(R.drawable.selectable_background);
            download.setContentDescription(getString(R.string.download));
            download.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    enqueueStream(choice);
                }
            });
            int actionSize = dp(48);
            row.addView(download, new LinearLayout.LayoutParams(actionSize, actionSize));

            mStreamList.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            View divider = new View(mActivity);
            divider.setBackgroundColor(getResources().getColor(R.color.div_white));
            mStreamList.addView(divider, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 1));
        }
        updateMagnet();
    }

    private void selectStream(StreamChoice choice) {
        mSelectedQuality = choice.key;
        mSelectedTorrent = choice.torrent;
        updateMagnet();
    }

    private StreamInfo streamInfoFor(StreamChoice choice) {
        selectStream(choice);
        return new StreamInfo(mEpisode, mShow, choice.torrent.getUrl(), choice.torrent.getFile(),
                mSelectedSubtitleLanguage, choice.key);
    }

    private void playStreamChoice(StreamChoice choice) {
        smoothDismiss();
        ((MediaDetailActivity) getActivity()).playStream(streamInfoFor(choice));
    }

    private void enqueueStream(StreamChoice choice) {
        MediaDetailActivity activity = (MediaDetailActivity) getActivity();
        if (activity.getTorrentService() == null) {
            Toast.makeText(activity, R.string.download_service_unavailable, Toast.LENGTH_SHORT).show();
            return;
        }
        activity.getTorrentService().enqueueDownload(
                DownloadItem.fromStreamInfo(streamInfoFor(choice), choice.torrent));
        Toast.makeText(activity, R.string.download_queued, Toast.LENGTH_SHORT).show();
    }

    private String streamTitle(Media.Torrent torrent) {
        String name = torrent.getName();
        return TextUtils.isEmpty(name) ? torrent.getFile() : name;
    }

    private String streamMetadata(Media.Torrent torrent) {
        String size = torrent.getSizeBytes() == 0L ? "size unknown" : formatSize(torrent.getSizeBytes());
        String source = TextUtils.isEmpty(torrent.getSource()) ? "Torrentio" : torrent.getSource();
        return (TextUtils.isEmpty(torrent.getQuality()) ? "stream" : torrent.getQuality())
                + " • " + value(torrent.getSeeds()) + " seeds • " + size + " • " + source;
    }

    private void updateStreamSizeLabel(int maxGb) {
        if (maxGb == 0) {
            mStreamSizeLabel.setText(R.string.stream_size_any);
        } else {
            mStreamSizeLabel.setText(getString(R.string.stream_size_gb, maxGb));
        }
    }

    private String formatSize(long bytes) {
        double gb = bytes / (1024d * 1024d * 1024d);
        if (gb >= 1d) {
            return String.format(Locale.US, "%.2f GB", gb);
        }
        return String.format(Locale.US, "%.0f MB", bytes / (1024d * 1024d));
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private int value(Integer value) {
        return value == null ? 0 : value;
    }

    private void updateMagnet() {
        if (mOpenMagnet == null || mSelectedTorrent == null) {
            return;
        }

        if (mMagnet == null) {
            mMagnet = new Magnet(mActivity, mSelectedTorrent.getUrl());
        }
        mMagnet.setUrl(mSelectedTorrent.getUrl());

        if (!mMagnet.canOpen()) {
            mOpenMagnet.setVisibility(View.GONE);
        } else {
            mOpenMagnet.setVisibility(View.VISIBLE);
        }
    }

    @OnClick(R.id.synopsis)
    public void readMoreClick(View v) {
        if (getFragmentManager().findFragmentByTag("overlay_fragment") != null)
            return;
        SynopsisDialogFragment synopsisDialogFragment = new SynopsisDialogFragment();
        Bundle b = new Bundle();
        b.putString("text", mEpisode.overview);
        synopsisDialogFragment.setArguments(b);
        synopsisDialogFragment.show(getFragmentManager(), "overlay_fragment");
    }

    @OnClick(R.id.play_button)
    public void playClick() {
        if (mSelectedTorrent == null) {
            Toast.makeText(mActivity, R.string.no_streams_available, Toast.LENGTH_SHORT).show();
            return;
        }
        smoothDismiss();
        StreamInfo streamInfo = new StreamInfo(mEpisode, mShow, mSelectedTorrent.getUrl(),
                mSelectedTorrent.getFile(), mSelectedSubtitleLanguage, mSelectedQuality);
        ((MediaDetailActivity) getActivity()).playStream(streamInfo);
    }

    @Nullable
    @OnClick(R.id.magnet)
    public void openMagnet() {
        if (mMagnet != null) {
            mMagnet.open(mActivity);
        }
    }

    @OnClick(R.id.placeholder)
    public void outsideClick() {
        smoothDismiss();
    }

    private static final class StreamChoice {
        private final String key;
        private final Media.Torrent torrent;

        private StreamChoice(String key, Media.Torrent torrent) {
            this.key = key;
            this.torrent = torrent;
        }
    }

    private void onSubtitleLanguageSelected(String language) {
        mSelectedSubtitleLanguage = language;
        if (!language.equals("no-subs")) {
            final Locale locale = LocaleUtils.toLocale(language);
            ThreadUtils.runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    mSubtitles.setText(StringUtils.uppercaseFirst(locale.getDisplayName(locale)));
                }
            });
        } else {
            ThreadUtils.runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    mSubtitles.setText(R.string.no_subs);
                }
            });
        }
    }

}
