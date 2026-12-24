package butter.droid.base.subs;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import androidx.annotation.NonNull;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import butter.droid.base.providers.media.models.Episode;
import butter.droid.base.providers.media.models.Media;
import butter.droid.base.providers.media.models.Movie;
import butter.droid.base.providers.subs.SubsProvider;
import butter.droid.base.torrent.StreamInfo;
import butter.droid.base.utils.FileUtils;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.Response;

public class SubtitleDownloader {

    private static final ExecutorService PARSER = Executors.newSingleThreadExecutor();
    private final SubsProvider subsProvider;
    private final Media media;
    private final WeakReference<Context> contextReference;

    private String subtitleLanguage;
    private WeakReference<ISubtitleDownloaderListener> listenerReference;

    public SubtitleDownloader(@NonNull SubsProvider subsProvider, @NonNull Context context, @NonNull StreamInfo streamInfo, @NonNull String language) {
        if (language.equals(SubsProvider.SUBTITLE_LANGUAGE_NONE)) throw new IllegalArgumentException("language must be specified");

        this.subsProvider = subsProvider;
        contextReference = new WeakReference<>(context);
        subtitleLanguage = language;

        media = streamInfo.getMedia();
        if (media == null) throw new IllegalArgumentException("media from StreamInfo must not null");
    }

    public void downloadSubtitle() {
        if (listenerReference == null) throw new IllegalArgumentException("listener must not null. Call setSubtitleDownloaderListener() to sets one");
        if (contextReference.get() == null) return;
        if (media.subtitles == null || !media.subtitles.containsKey(subtitleLanguage)) {
            if (!subsProvider.isAvailable()) {
                onSubtitleDownloadFailed();
                return;
            }
            SubsProvider.Callback lookup = new SubsProvider.Callback() {
                @Override public void onSuccess(Map<String, String> subtitles) {
                    if (subtitles == null || !subtitles.containsKey(subtitleLanguage)) {
                        onSubtitleDownloadFailed();
                        return;
                    }
                    media.subtitles = subtitles;
                    downloadResolvedSubtitle();
                }
                @Override public void onFailure(Exception error) { onSubtitleDownloadFailed(); }
            };
            if (media instanceof Movie) subsProvider.getList((Movie) media, lookup);
            else if (media instanceof Episode) subsProvider.getList((Episode) media, lookup);
            else onSubtitleDownloadFailed();
            return;
        }
        downloadResolvedSubtitle();
    }

    private void downloadResolvedSubtitle() {
        subsProvider.download(media, subtitleLanguage, new Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                onSubtitleDownloadFailed();
            }

            @Override
            public void onResponse(Call call, Response response) throws IOException {
                onSubtitleDownloadSuccess();
            }
        });
    }

    public void parseSubtitle(@NonNull File subtitleFile) {
        if (listenerReference == null) throw new IllegalArgumentException("listener must not null. Call setSubtitleDownloaderListener() to sets one");
        if (listenerReference.get() == null) return;
        final WeakReference<ISubtitleDownloaderListener> listener = listenerReference;
        final String language = subtitleLanguage;
        PARSER.execute(() -> {
            TimedTextObject result = null;
            try (FileInputStream input = new FileInputStream(subtitleFile)) {
                result = new FormatSRT().parseFile(subtitleFile.toString(),
                        FileUtils.inputstreamToCharsetString(input, language).split("\n"));
            } catch (IOException | RuntimeException ignored) {
                // Report a failed parse to the listener on the main thread.
            }
            final TimedTextObject parsed = result;
            new Handler(Looper.getMainLooper()).post(() -> {
                ISubtitleDownloaderListener target = listener.get();
                if (target != null) target.onSubtitleDownloadCompleted(parsed != null, parsed);
            });
        });
    }

    public void setSubtitleDownloaderListener(ISubtitleDownloaderListener listener) {
        if (listener == null) throw new IllegalArgumentException("listener must not null");
        listenerReference = new WeakReference<>(listener);
    }

    public static File getDownloadedSubtitleFile(
            @NonNull Context context,
            @NonNull Media media,
            @NonNull String language) throws FileNotFoundException {
        if (language.equals(SubsProvider.SUBTITLE_LANGUAGE_NONE)) throw new IllegalArgumentException("language must be specified");

        File subtitleFile = new File(
                SubsProvider.getStorageLocation(context),
                SubsProvider.subtitleFileName(media, language) + ".srt");

        if (subtitleFile.exists()) return subtitleFile;
        throw new FileNotFoundException("Subtitle file does not exists");
    }

    /**
     * Invoked when subtitle download finished successfully.
     */
    private void onSubtitleDownloadSuccess() {
        if (contextReference.get() == null || listenerReference == null
                || listenerReference.get() == null) return;

        Context context = contextReference.get();
        try {
            File subtitleFile = getDownloadedSubtitleFile(context, media, subtitleLanguage);
            parseSubtitle(subtitleFile);
        } catch (FileNotFoundException e) {
            onSubtitleDownloadFailed();
        }
    }

    /**
     * Invoked when subtitle download failed.
     */
    private void onSubtitleDownloadFailed() {
        subtitleLanguage = SubsProvider.SUBTITLE_LANGUAGE_NONE;
        new Handler(Looper.getMainLooper()).post(() -> {
            ISubtitleDownloaderListener listener = listenerReference == null ? null : listenerReference.get();
            if (listener != null) listener.onSubtitleDownloadCompleted(false, null);
        });
    }

    public interface ISubtitleDownloaderListener {
        void onSubtitleDownloadCompleted(boolean isSuccessful, TimedTextObject subtitleFile);
    }
}
