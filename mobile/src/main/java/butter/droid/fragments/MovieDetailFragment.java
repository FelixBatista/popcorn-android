package butter.droid.fragments;

import android.annotation.TargetApi;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import androidx.annotation.Nullable;
import com.google.android.material.snackbar.Snackbar;
import android.text.Layout;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RatingBar;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.ArrayAdapter;
import android.widget.TextView;
import android.widget.Toast;

import com.squareup.picasso.Picasso;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.inject.Inject;

import butter.droid.MobileButterApplication;
import butter.droid.R;
import butter.droid.activities.VideoPlayerActivity;
import butter.droid.base.ButterApplication;
import butter.droid.base.content.preferences.Prefs;
import butter.droid.base.manager.provider.ProviderManager;
import butter.droid.base.manager.youtube.YouTubeManager;
import butter.droid.base.providers.media.models.Media;
import butter.droid.base.providers.media.models.Movie;
import butter.droid.base.providers.subs.SubsProvider;
import butter.droid.base.torrent.DownloadItem;
import butter.droid.base.torrent.Magnet;
import butter.droid.base.torrent.StreamInfo;
import butter.droid.base.torrent.TorrentHealth;
import butter.droid.base.utils.LocaleUtils;
import butter.droid.base.utils.PixelUtils;
import butter.droid.base.utils.PrefUtils;
import butter.droid.base.utils.StringUtils;
import butter.droid.base.utils.ThreadUtils;
import butter.droid.base.utils.VersionUtils;
import butter.droid.fragments.base.BaseDetailFragment;
import butter.droid.fragments.dialog.SynopsisDialogFragment;
import butter.droid.widget.OptionSelector;
import butterknife.BindView;
import butterknife.ButterKnife;
import butterknife.OnClick;

public class MovieDetailFragment extends BaseDetailFragment {

    @Inject
    ProviderManager providerManager;
    @Inject
    YouTubeManager youTubeManager;

    private static final String ARG_MOVIE = "movie";
    private Movie mMovie;
    private String mSelectedSubtitleLanguage, mSelectedQuality, mContentLocale;
    private Magnet mMagnet;
    private Media.Torrent mSelectedTorrent;
    private final ArrayList<StreamChoice> mAllStreams = new ArrayList<>();
    private boolean mQualityFilterTouched;

    @BindView(R.id.play_button)
    ImageButton mPlayButton;
    @BindView(R.id.title)
    TextView mTitle;
    @BindView(R.id.health)
    ImageView mHealth;
    @BindView(R.id.meta)
    TextView mMeta;
    @BindView(R.id.synopsis)
    TextView mSynopsis;
    @BindView(R.id.read_more)
    Button mReadMore;
    @BindView(R.id.watch_trailer)
    Button mWatchTrailer;
    @BindView(R.id.magnet)
    ImageButton mOpenMagnet;
    @BindView(R.id.rating)
    RatingBar mRating;
    @BindView(R.id.subtitles)
    OptionSelector mSubtitles;
    @BindView(R.id.quality)
    OptionSelector mQuality;
    @BindView(R.id.stream_quality_filter)
    Spinner mStreamQualityFilter;
    @BindView(R.id.stream_size_label)
    TextView mStreamSizeLabel;
    @BindView(R.id.stream_size_filter)
    SeekBar mStreamSizeFilter;
    @BindView(R.id.stream_list)
    LinearLayout mStreamList;
    @Nullable
    @BindView(R.id.cover_image)
    ImageView mCoverImage;

    public static MovieDetailFragment newInstance(Movie movie) {
        MovieDetailFragment fragment = new MovieDetailFragment();
        Bundle arguments = new Bundle();
        arguments.putParcelable(ARG_MOVIE, movie);
        fragment.setArguments(arguments);
        return fragment;
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        MobileButterApplication.getAppContext()
                .getComponent()
                .inject(this);
        if (getArguments() != null) {
            mMovie = getArguments().getParcelable(ARG_MOVIE);
        }
    }

    @TargetApi(Build.VERSION_CODES.JELLY_BEAN)
    @Override
    public View onCreateView(LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        mRoot = inflater.inflate(R.layout.fragment_moviedetail, container, false);
        if (VersionUtils.isJellyBean() && container != null) {
            mRoot.setMinimumHeight(container.getMinimumHeight());
        }
        ButterKnife.bind(this, mRoot);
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
                PrefUtils.save(getActivity(), Prefs.STREAM_MAX_SIZE_GB, seekBar.getProgress());
                renderStreams();
            }
        });
        mStreamSizeFilter.setProgress(Math.min(mStreamSizeFilter.getMax(), Math.max(0,
                PrefUtils.get(getActivity(), Prefs.STREAM_MAX_SIZE_GB, 0))));

        String language = PrefUtils.get(getActivity(), Prefs.LOCALE, ButterApplication.getSystemLanguage());
        String content_language = PrefUtils.get(getActivity(), Prefs.CONTENT_LOCALE, language);
        mContentLocale = LocaleUtils.toLocale(content_language).getLanguage();

        if(mMovie != null) {

            if (!VersionUtils.isJellyBean()) {
                mPlayButton.setBackgroundDrawable(PixelUtils.changeDrawableColor(mPlayButton.getContext(), R.drawable.play_button_circle, mMovie.color));
            } else {
                mPlayButton.setBackground(PixelUtils.changeDrawableColor(mPlayButton.getContext(), R.drawable.play_button_circle, mMovie.color));
            }

            mTitle.setText(mMovie.title);
            if (!TextUtils.isEmpty(mMovie.rating) && !"-1".equals(mMovie.rating)) {
                try {
                    Double rating = Double.parseDouble(mMovie.rating);
                    mRating.setProgress(rating.intValue());
                    mRating.setContentDescription("Rating: " + rating.intValue() + " out of 10");
                    mRating.setVisibility(View.VISIBLE);
                } catch (NumberFormatException ignored) {
                    mRating.setVisibility(View.GONE);
                }
            } else {
                mRating.setVisibility(View.GONE);
            }

            String metaDataStr = mMovie.year;
            if (!TextUtils.isEmpty(mMovie.runtime)) {
                metaDataStr += " • ";
                metaDataStr += mMovie.runtime.matches(".*[A-Za-z].*")
                        ? mMovie.runtime : mMovie.runtime + " " + getString(R.string.minutes);
            }

            if (!TextUtils.isEmpty(mMovie.genre)) {
                metaDataStr += " • ";
                metaDataStr += mMovie.genre;
            }

            mMeta.setText(metaDataStr);

            if (!TextUtils.isEmpty(mMovie.synopsis)) {
                mSynopsis.setText(mMovie.synopsis);
                mSynopsis.post(new Runnable() {
                    @Override
                    public void run() {
                        boolean ellipsized = false;
                        Layout layout = mSynopsis.getLayout();
                        if (layout == null) return;
                        int lines = layout.getLineCount();
                        if (lines > 0) {
                            int ellipsisCount = layout.getEllipsisCount(lines - 1);
                            if (ellipsisCount > 0) {
                                ellipsized = true;
                            }
                        }
                        mReadMore.setVisibility(ellipsized ? View.VISIBLE : View.GONE);
                    }
                });
            } else {
                mSynopsis.setClickable(false);
                mReadMore.setVisibility(View.GONE);
            }

            mWatchTrailer.setVisibility(mMovie.trailer == null || mMovie.trailer.isEmpty() ? View.GONE : View.VISIBLE);

            mSubtitles.setFragmentManager(getFragmentManager());
            mQuality.setFragmentManager(getFragmentManager());
            mSubtitles.setTitle(R.string.subtitles);
            mQuality.setTitle(R.string.quality);

            mSubtitles.setText(R.string.loading_subs);
            mSubtitles.setClickable(false);

            if (providerManager.hasCurrentSubsProvider()) {
                providerManager.getCurrentSubsProvider().getList(mMovie, new SubsProvider.Callback() {
                    @Override
                    public void onSuccess(final Map<String, String> subtitles) {
                        ThreadUtils.runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if (!isAdded() || mMovie == null || mSubtitles == null) {
                                    return;
                                }
                                if (subtitles == null || subtitles.isEmpty()) {
                                    mSubtitles.setText(R.string.no_subs_available);
                                    mSubtitles.setClickable(false);
                                    return;
                                }
                                mMovie.subtitles = subtitles;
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
                                if (isAdded() && mSubtitles != null) {
                                    mSubtitles.setData(new String[0]);
                                    mSubtitles.setClickable(true);
                                }
                            }
                        });
                    }
                });
            } else {
                mSubtitles.setClickable(false);
                mSubtitles.setText(R.string.no_subs_available);
            }

            mAllStreams.clear();
            if (mMovie.torrents.size() > 0) {
                final Map<String, Media.Torrent> qList = mMovie.torrents.get(mContentLocale);
                if (qList != null && !qList.isEmpty()) {
                    for (Map.Entry<String, Media.Torrent> entry : qList.entrySet()) {
                        mAllStreams.add(new StreamChoice(entry.getKey(), entry.getValue()));
                    }
                    setupQualityFilter();
                }
            }
            renderStreams();

            if (mCoverImage != null) {
                Picasso.get().load(mMovie.image).into(mCoverImage);
            }
        }

        return mRoot;
    }

    @Override
    public void onAttach(Context context) {
        super.onAttach(context);
        if (context instanceof FragmentListener)
            mCallback = (FragmentListener) context;
    }

    @Override
    public void onDetach() {
        super.onDetach();
    }

    private void setupQualityFilter() {
        if (mStreamQualityFilter == null) {
            return;
        }
        final ArrayList<String> qualities = new ArrayList<>();
        qualities.add(getString(R.string.stream_quality_all));
        for (StreamChoice choice : mAllStreams) {
            String quality = choice.torrent.getQuality();
            if (TextUtils.isEmpty(quality)) {
                quality = choice.key;
            }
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
            mPlayButton.setAlpha(0.45f);
            mHealth.setVisibility(View.GONE);
            mOpenMagnet.setVisibility(View.GONE);
            return;
        }
        mPlayButton.setEnabled(true);
        mPlayButton.setAlpha(1f);

        String selectedQuality = null;
        if (mStreamQualityFilter != null && mStreamQualityFilter.getSelectedItem() != null) {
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
            empty.setPadding(0, 16, 0, 16);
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
            selectStream(visible.get(0), false);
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
        renderHealth();
        updateMagnet();
    }

    private void selectStream(StreamChoice choice, boolean refresh) {
        mSelectedQuality = choice.key;
        mSelectedTorrent = choice.torrent;
        if (refresh) {
            renderHealth();
            updateMagnet();
        }
    }

    private StreamInfo streamInfoFor(StreamChoice choice) {
        selectStream(choice, true);
        return new StreamInfo(mMovie, null, choice.torrent.getUrl(), choice.torrent.getFile(),
                mSelectedSubtitleLanguage, choice.key);
    }

    private void playStreamChoice(StreamChoice choice) {
        if (mCallback != null) {
            mCallback.playStream(streamInfoFor(choice));
        }
    }

    private void enqueueStream(StreamChoice choice) {
        if (mActivity.getTorrentService() == null) {
            Toast.makeText(mActivity, R.string.download_service_unavailable, Toast.LENGTH_SHORT).show();
            return;
        }
        mActivity.getTorrentService().enqueueDownload(
                DownloadItem.fromStreamInfo(streamInfoFor(choice), choice.torrent));
        Toast.makeText(mActivity, R.string.download_queued, Toast.LENGTH_SHORT).show();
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
        if (mStreamSizeLabel == null) {
            return;
        }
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

    private void renderHealth() {
        Media.Torrent torrent = getSelectedTorrent();
        if (torrent == null) {
            return;
        }
        if (mHealth.getVisibility() == View.GONE) {
            mHealth.setVisibility(View.VISIBLE);
        }
        TorrentHealth health = TorrentHealth.calculate(value(torrent.getSeeds()), value(torrent.getPeers()));
        mHealth.setImageResource(health.getImageResource());
    }

    private void updateMagnet() {
        Media.Torrent torrent = getSelectedTorrent();
        if (torrent == null) {
            return;
        }
        if (mMagnet == null) {
            mMagnet = new Magnet(mActivity, torrent.getUrl());
        }
        mMagnet.setUrl(torrent.getUrl());

        if (!mMagnet.canOpen()) {
            mOpenMagnet.setVisibility(View.GONE);
        } else {
            mOpenMagnet.setVisibility(View.VISIBLE);
        }
    }

    @OnClick(R.id.read_more)
    public void openReadMore(View v) {
        if (getFragmentManager().findFragmentByTag("overlay_fragment") != null)
            return;
        SynopsisDialogFragment synopsisDialogFragment = new SynopsisDialogFragment();
        Bundle b = new Bundle();
        b.putString("text", mMovie.synopsis);
        synopsisDialogFragment.setArguments(b);
        synopsisDialogFragment.show(getFragmentManager(), "overlay_fragment");
    }

    @OnClick(R.id.watch_trailer)
    public void openTrailer(View v) {
        if (!youTubeManager.isYouTubeUrl(mMovie.trailer)) {
            VideoPlayerActivity.startActivity(mActivity,
                    new StreamInfo(mMovie, null, null, "", null, "", mMovie.trailer));
        } else {
            youTubeManager.openVideo(mActivity, mMovie.trailer);
        }
    }

    @OnClick(R.id.play_button)
    public void play() {
        Media.Torrent torrent = getSelectedTorrent();
        if (torrent == null || mCallback == null) {
            Toast.makeText(mActivity, R.string.no_streams_available, Toast.LENGTH_SHORT).show();
            return;
        }
        StreamInfo streamInfo = new StreamInfo(mMovie, null, torrent.getUrl(), torrent.getFile(),
                mSelectedSubtitleLanguage, mSelectedQuality);
        mCallback.playStream(streamInfo);
    }

    @OnClick(R.id.magnet)
    public void openMagnet() {
        if (mMagnet != null) {
            mMagnet.open(mActivity);
        }
    }

    @OnClick(R.id.health)
    public void clickHealth() {
        Media.Torrent selected = getSelectedTorrent();
        if (selected == null) {
            return;
        }
        int seeds = selected.getSeeds();
        int peers = selected.getPeers();
        TorrentHealth health = TorrentHealth.calculate(seeds, peers);

        final Snackbar snackbar = Snackbar.make(mRoot, getString(R.string.health_info, getString(health.getStringResource()), seeds, peers), Snackbar.LENGTH_LONG);
        snackbar.setAction(R.string.close, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                snackbar.dismiss();
            }
        });
        snackbar.show();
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
    
    private Media.Torrent getSelectedTorrent() {
        if (mSelectedTorrent != null) {
            return mSelectedTorrent;
        }
        if (mMovie == null || mMovie.torrents == null) {
            return null;
        }
        Map<String, Media.Torrent> torrents = mMovie.torrents.get(mContentLocale);
        return torrents == null ? null : torrents.get(mSelectedQuality);
    }

    private static final class StreamChoice {
        private final String key;
        private final Media.Torrent torrent;

        private StreamChoice(String key, Media.Torrent torrent) {
            this.key = key;
            this.torrent = torrent;
        }
    }
}
