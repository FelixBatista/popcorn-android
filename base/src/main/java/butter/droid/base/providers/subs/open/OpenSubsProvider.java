/* This file is part of Butter. Distributed under GPL-3.0-or-later. */
package butter.droid.base.providers.subs.open;

import android.content.Context;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import butter.droid.base.content.preferences.ServiceEndpoints;
import butter.droid.base.providers.media.models.Episode;
import butter.droid.base.providers.media.models.Media;
import butter.droid.base.providers.media.models.Movie;
import butter.droid.base.providers.subs.SubsProvider;
import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/** OpenSubtitles.com REST integration. File IDs are resolved only when a subtitle is selected. */
public final class OpenSubsProvider extends SubsProvider {
    private static final String API = "https://api.opensubtitles.com/api/v1/";
    private static final String USER_AGENT = "PopcornTimeAndroid v0.3.6";
    private static final String FILE_PREFIX = "opensubtitles-file:";
    private static final MediaType JSON = MediaType.get("application/json");
    private final Context context;
    private final OkHttpClient apiClient;

    public OpenSubsProvider(Context context, OkHttpClient client, ObjectMapper mapper) {
        super(context, client, mapper);
        this.context = context.getApplicationContext();
        // Never forward the API key to a redirected host.
        this.apiClient = client.newBuilder().followRedirects(false).followSslRedirects(false).build();
    }

    @Override public boolean isAvailable() {
        return !ServiceEndpoints.subtitleKey(context).isEmpty();
    }

    @Override public void getList(Movie movie, Callback callback) {
        search(movie == null ? null : movie.imdbId, 0, 0, callback);
    }

    @Override public void getList(Episode episode, Callback callback) {
        if (episode == null || episode.season <= 0 || episode.episode <= 0) {
            callback.onFailure(new IOException("Missing episode identity"));
            return;
        }
        search(episode.imdbId, episode.season, episode.episode, callback);
    }

    private void search(String imdbId, int season, int episode, Callback callback) {
        String id = numericImdbId(imdbId);
        if (!isAvailable() || id == null) {
            callback.onFailure(new IOException("OpenSubtitles API key or IMDb ID missing"));
            return;
        }
        HttpUrl.Builder url = HttpUrl.parse(API + "subtitles").newBuilder();
        if (season > 0) {
            url.addQueryParameter("episode_number", Integer.toString(episode));
            url.addQueryParameter("parent_imdb_id", id);
            url.addQueryParameter("season_number", Integer.toString(season));
        } else {
            url.addQueryParameter("imdb_id", id);
        }
        request(new Request.Builder().url(url.build()), new okhttp3.Callback() {
            @Override public void onFailure(Call call, IOException error) { callback.onFailure(error); }
            @Override public void onResponse(Call call, Response response) {
                try (Response closeable = response) {
                    JsonNode root = readResponse(closeable);
                    callback.onSuccess(parseSubtitles(root));
                } catch (IOException | RuntimeException error) {
                    callback.onFailure(error);
                }
            }
        });
    }

    @Override public Call download(Media media, String language, okhttp3.Callback callback) {
        String value = media == null || media.subtitles == null ? null : media.subtitles.get(language);
        if (value == null || !value.startsWith(FILE_PREFIX)) return super.download(media, language, callback);
        String fileId = value.substring(FILE_PREFIX.length());
        if (!isAvailable() || !fileId.matches("[0-9]+")) {
            callback.onFailure(null, new IOException("Invalid OpenSubtitles file ID or API key"));
            return null;
        }
        String body = "{\"file_id\":" + fileId + ",\"sub_format\":\"srt\"}";
        return request(new Request.Builder().url(API + "download").post(RequestBody.create(body, JSON)),
                new okhttp3.Callback() {
                    @Override public void onFailure(Call call, IOException error) { callback.onFailure(call, error); }
                    @Override public void onResponse(Call call, Response response) {
                        try (Response closeable = response) {
                            String link = readResponse(closeable).path("link").asText("");
                            HttpUrl url = HttpUrl.parse(link);
                            if (url == null || !url.isHttps() || !url.username().isEmpty() || !url.password().isEmpty()) {
                                throw new IOException("Invalid subtitle download link");
                            }
                            downloadUrl(media, language, url.toString(), "subtitle.srt", callback);
                        } catch (IOException | RuntimeException error) {
                            callback.onFailure(call, error instanceof IOException ? (IOException) error : new IOException(error));
                        }
                    }
                });
    }

    private Call request(Request.Builder builder, okhttp3.Callback callback) {
        Request request = builder.header("Api-Key", ServiceEndpoints.subtitleKey(context))
                .header("User-Agent", USER_AGENT).header("Accept", "application/json")
                .tag(OpenSubsProvider.class).build();
        Call call = apiClient.newCall(request);
        call.enqueue(callback);
        return call;
    }

    private JsonNode readResponse(Response response) throws IOException {
        if (!response.isSuccessful() || response.body() == null) {
            throw new IOException("OpenSubtitles returned HTTP " + response.code());
        }
        JsonNode node = mapper.readTree(response.body().string());
        if (node == null) throw new IOException("Empty OpenSubtitles response");
        return node;
    }

    static String numericImdbId(String value) {
        if (value == null) return null;
        String id = value.trim().toLowerCase(Locale.US);
        if (id.startsWith("tt")) id = id.substring(2);
        if (!id.matches("[0-9]+")) return null;
        return id.replaceFirst("^0+(?!$)", "");
    }

    static Map<String, String> parseSubtitles(JsonNode root) {
        Map<String, String> result = new LinkedHashMap<>();
        Map<String, Integer> scores = new HashMap<>();
        JsonNode rows = root.path("data");
        if (!rows.isArray()) return result;
        for (JsonNode row : rows) {
            JsonNode attributes = row.path("attributes");
            String language = attributes.path("language").asText("").toLowerCase(Locale.US);
            JsonNode files = attributes.path("files");
            if (!language.matches("[a-z]{2,3}(-[a-z]{2})?") || !files.isArray() || files.size() == 0) continue;
            long fileId = files.get(0).path("file_id").asLong(0);
            if (fileId <= 0) continue;
            int score = attributes.path("download_count").asInt(0);
            if (!scores.containsKey(language) || score > scores.get(language)) {
                result.put(language, FILE_PREFIX + fileId);
                scores.put(language, score);
            }
        }
        return result;
    }
}
