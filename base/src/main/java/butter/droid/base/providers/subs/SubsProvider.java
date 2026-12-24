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

package butter.droid.base.providers.subs;

import android.content.Context;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import butter.droid.base.content.preferences.Prefs;
import butter.droid.base.providers.BaseProvider;
import butter.droid.base.providers.media.models.Episode;
import butter.droid.base.providers.media.models.Media;
import butter.droid.base.providers.media.models.Movie;
import butter.droid.base.subs.FormatASS;
import butter.droid.base.subs.FormatSRT;
import butter.droid.base.subs.TimedTextObject;
import butter.droid.base.utils.FileUtils;
import butter.droid.base.utils.PrefUtils;
import butter.droid.base.utils.StorageUtils;
import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import timber.log.Timber;

public abstract class SubsProvider extends BaseProvider {
    public static final String SUBTITLE_LANGUAGE_NONE = "no-subs";

    private static List<String> SUB_EXTENSIONS = Arrays.asList("srt", "ssa", "ass");

    private final Context context;
    private final OkHttpClient client;

    public SubsProvider(Context context, OkHttpClient client, ObjectMapper mapper) {
        super(client, mapper);
        this.context = context;
        this.client = client;
    }

    public static File getStorageLocation(Context context) {
        return new File(PrefUtils.get(context, Prefs.STORAGE_LOCATION, StorageUtils.getIdealCacheDirectory(context).toString()) + "/subs/");
    }

    /**
     * @param media        Media data
     * @param languageCode Code of language
     * @param callback     Network callback
     * @return Call
     */
    public Call download(final Media media, final String languageCode, final okhttp3.Callback callback) {
        String url = media == null || media.subtitles == null ? null : media.subtitles.get(languageCode);
        return downloadUrl(media, languageCode, url, null, callback);
    }

    /** Downloads a subtitle URL, using an optional filename to identify its format. */
    protected Call downloadUrl(final Media media, final String languageCode, final String url,
                               final String filename, final okhttp3.Callback callback) {
        if (media != null && url != null && !url.isEmpty()) {
            try {
                Request request = new Request.Builder().url(url).build();
                Call call = client.newCall(request);

                final File subsDirectory = getStorageLocation(context);
                final String fileName = subtitleFileName(media, languageCode);
                final File srtPath = new File(subsDirectory, fileName + ".srt");

                if (srtPath.exists()) {
                    callback.onResponse(null, null);
                    return call;
                }

                call.enqueue(new okhttp3.Callback() {
                    @Override
                    public void onFailure(Call call, IOException e) {
                        callback.onFailure(call, e);
                    }

                    @Override
                    public void onResponse(Call call, Response response) throws IOException {
                        if (response.isSuccessful()) {
                            InputStream inputStream = null;
                            boolean failure = false;
                            try {
                                if (!subsDirectory.isDirectory() && !subsDirectory.mkdirs()) {
                                    throw new IOException("Could not create subtitle directory");
                                }
                                if (srtPath.exists()) {
                                    File to = new File(subsDirectory, "temp" + System.currentTimeMillis());
                                    if (!srtPath.renameTo(to)) {
                                        Timber.w("Could not rename file: " + srtPath.getAbsolutePath());
                                    }
                                    if (!to.delete()) {
                                        Timber.w("Could not delete file: " + to.getAbsolutePath());
                                    }
                                }

                                if (response.body() == null) {
                                    throw new IOException("Empty subtitle response");
                                }
                                inputStream = response.body().byteStream();
                                String urlString = filename == null ? response.request().url().encodedPath() : filename;

                                if (urlString.contains(".zip") || urlString.contains(".gz")) {
                                    SubsProvider.unpack(inputStream, srtPath, languageCode);
                                } else if (SubsProvider.isSubFormat(urlString)) {
                                    parseFormatAndSave(urlString, srtPath, languageCode, inputStream);
                                } else {
                                    callback.onFailure(call, new IOException("FatalParsingException"));
                                    failure = true;
                                }
                            } catch (IOException e) {
                                e.printStackTrace();
                                callback.onFailure(call, e);
                                failure = true;
                            } finally {
                                if (inputStream != null) {
                                    inputStream.close();
                                }
                                response.close();
                                if (!failure) callback.onResponse(call, response);
                            }
                        } else {
                            response.close();
                            callback.onFailure(call, new IOException("Unknown error"));
                        }
                    }
                });

                return call;
            } catch (RuntimeException | IOException e) {
                e.printStackTrace();
            }
        }
        callback.onFailure(null, new IOException("Wrong media"));
        return null;
    }

    public static String subtitleFileName(Media media, String languageCode) {
        String id = media.videoId == null ? "video" : media.videoId.replaceAll("[^A-Za-z0-9._-]", "_");
        String language = languageCode == null ? "unknown" : languageCode.replaceAll("[^A-Za-z0-9_-]", "_");
        return id + "-" + language;
    }

    /** Whether automatic subtitle lookup is configured. */
    public boolean isAvailable() { return true; }

    /**
     * Unpack ZIP and save SRT
     *
     * @param is           InputStream from network
     * @param srtPath      Path where SRT should be saved
     * @param languageCode The language code
     * @throws IOException
     */
    private static void unpack(InputStream is, File srtPath, String languageCode) throws IOException {
        ZipInputStream zis = new ZipInputStream(new BufferedInputStream(is));
        try {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String filename = entry.getName();
                if (!entry.isDirectory() && !filename.contains("_MACOSX") && isSubFormat(filename)) {
                    parseFormatAndSave(filename, srtPath, languageCode, zis);
                    return;
                }
            }
            throw new IOException("Archive contains no supported subtitle file");
        } finally {
            zis.close();
        }
    }

    /**
     * Test if file is subtitle format
     *
     * @param filename Name of file
     * @return is subtitle?
     */
    private static boolean isSubFormat(String filename) {
        if (filename == null) {
            return false;
        }
        String lower = filename.toLowerCase(java.util.Locale.US);
        for (String ext : SUB_EXTENSIONS) {
            if (lower.endsWith("." + ext)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Parse the text, convert and save to SRT file
     *
     * @param inputUrl     Original network location
     * @param srtPath      Place where SRT should be saved
     * @param languageCode The language code
     * @param inputStream  InputStream of data  @throws IOException
     */
    private static void parseFormatAndSave(String inputUrl, File srtPath, String languageCode, InputStream inputStream) throws IOException {
        TimedTextObject subtitleObject = null;

        String inputString = FileUtils.inputstreamToCharsetString(inputStream, languageCode);
        String[] inputText = inputString.split("\n|\r\n");

        String lowerUrl = inputUrl == null ? "" : inputUrl.toLowerCase(java.util.Locale.US);
        if (lowerUrl.endsWith(".ass") || lowerUrl.endsWith(".ssa")) {
            FormatASS formatASS = new FormatASS();
            subtitleObject = formatASS.parseFile(inputUrl, inputText);
        } else if (lowerUrl.endsWith(".srt")) {
            FormatSRT formatSRT = new FormatSRT();
            subtitleObject = formatSRT.parseFile(inputUrl, inputText);
        }

        if (subtitleObject != null) {
            FileUtils.saveStringFile(subtitleObject.toSRT(), srtPath);
        }
    }

    public abstract void getList(Movie movie, Callback callback);

    public abstract void getList(Episode episode, Callback callback);

    public interface Callback {
        void onSuccess(Map<String, String> items);

        void onFailure(Exception e);
    }
}
