package butter.droid.base.providers.media;

import android.content.Context;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import butter.droid.base.content.preferences.ServiceEndpoints;
import butter.droid.base.providers.BaseProvider;
import butter.droid.base.providers.media.models.Media;
import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** Resolves Stremio-compatible Torrentio streams into Popcorn Time torrents. */
public final class TorrentioProvider extends BaseProvider {

    private static final Pattern SEED_PATTERN = Pattern.compile("👤\\s*(\\d+)");
    private static final Pattern SIZE_PATTERN = Pattern.compile("💾\\s*([0-9]+(?:\\.[0-9]+)?)\\s*(MB|GB|TB)", Pattern.CASE_INSENSITIVE);
    private final Context context;

    public TorrentioProvider(Context context, OkHttpClient client, ObjectMapper mapper) {
        super(client, mapper);
        this.context = context.getApplicationContext();
    }

    public void getMovieStreams(String imdbId, Callback callback) {
        request("movie", imdbId, callback);
    }

    public void getEpisodeStreams(String imdbId, int season, int episode, Callback callback) {
        request("series", imdbId + ":" + season + ":" + episode, callback);
    }

    private void request(String type, String videoId, final Callback callback) {
        HttpUrl baseUrl = HttpUrl.parse(ServiceEndpoints.streams(context));
        if (baseUrl == null || videoId == null || videoId.isEmpty()) {
            callback.onFailure(new IOException("Invalid Torrentio URL or video id"));
            return;
        }

        HttpUrl url = baseUrl.newBuilder()
                .addPathSegment("stream")
                .addPathSegment(type)
                .addPathSegment(videoId + ".json")
                .build();
        enqueue(new Request.Builder().url(url).build(), new okhttp3.Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                callback.onFailure(e);
            }

            @Override
            public void onResponse(Call call, Response response) {
                try {
                    if (!response.isSuccessful() || response.body() == null) {
                        callback.onFailure(new IOException("Torrentio returned HTTP " + response.code()));
                        return;
                    }
                    List<Stream> streams = parse(response.body().string());
                    if (streams.isEmpty()) {
                        callback.onFailure(new IOException("Torrentio returned no streams"));
                    } else {
                        callback.onSuccess(streams);
                    }
                } catch (Exception e) {
                    callback.onFailure(e instanceof IOException ? (IOException) e : new IOException(e));
                } finally {
                    response.close();
                }
            }
        });
    }

    private List<Stream> parse(String response) throws IOException {
        JsonNode root = mapper.readTree(response);
        JsonNode streamNodes = root == null ? null : root.get("streams");
        List<Stream> streams = new ArrayList<>();
        Map<String, Integer> qualityCounts = new HashMap<>();
        if (streamNodes == null || !streamNodes.isArray()) {
            return streams;
        }

        for (JsonNode streamNode : streamNodes) {
            String infoHash = text(streamNode, "infoHash");
            if (infoHash.isEmpty()) {
                continue;
            }

            JsonNode hints = streamNode.get("behaviorHints");
            String filename = hints == null ? "" : text(hints, "filename");
            // Torrentio supplies fileIdx for multi-file torrents. Preserve it
            // rather than relying on a potentially duplicated display name.
            int fileIndex = streamNode.path("fileIdx").asInt(-1);
            String selectedFile = fileIndex >= 0 ? "__pct_file_index:" + fileIndex : filename;
            String title = text(streamNode, "title");
            String quality = quality(text(streamNode, "name"), title);
            String source = source(title);
            long sizeBytes = sizeBytes(title);
            int occurrence = qualityCounts.containsKey(quality) ? qualityCounts.get(quality) + 1 : 1;
            qualityCounts.put(quality, occurrence);
            String label = occurrence == 1 ? quality : quality + " (" + occurrence + ")";

            int seeds = seeds(title);
            String torrentUrl = magnet(streamNode, infoHash, filename, title);
            streams.add(new Stream(label, new Media.Torrent(torrentUrl, selectedFile, seeds, 0, infoHash,
                    title.isEmpty() ? filename : title, quality, source, sizeBytes)));
        }
        return streams;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value == null || value.isNull() ? "" : value.asText("").trim();
    }

    private static String quality(String name, String title) {
        String qualityText = name;
        String[] lines = name.split("\\r?\\n");
        if (lines.length > 1 && !lines[1].trim().isEmpty()) {
            qualityText = lines[1].trim();
        }
        Matcher matcher = Pattern.compile("(?i)(2160p|1440p|1080p|720p|480p|4k)")
                .matcher(qualityText + " " + title);
        if (!matcher.find()) {
            return "Torrentio";
        }
        return matcher.group(1).equalsIgnoreCase("4k") ? "2160p" : matcher.group(1).toLowerCase();
    }

    private static int seeds(String title) {
        Matcher matcher = SEED_PATTERN.matcher(title == null ? "" : title);
        return matcher.find() ? Integer.parseInt(matcher.group(1)) : 0;
    }

    private static long sizeBytes(String title) {
        Matcher matcher = SIZE_PATTERN.matcher(title == null ? "" : title);
        if (!matcher.find()) {
            return 0L;
        }
        double value = Double.parseDouble(matcher.group(1));
        String unit = matcher.group(2).toUpperCase();
        if ("TB".equals(unit)) {
            value *= 1024d * 1024d * 1024d * 1024d;
        } else if ("GB".equals(unit)) {
            value *= 1024d * 1024d * 1024d;
        } else {
            value *= 1024d * 1024d;
        }
        return Math.round(value);
    }

    private static String source(String title) {
        if (title == null) {
            return "";
        }
        int marker = title.indexOf("⚙");
        if (marker < 0) {
            return "";
        }
        String value = title.substring(marker + 1).trim();
        int newline = value.indexOf('\n');
        return (newline >= 0 ? value.substring(0, newline) : value).trim();
    }

    private static String magnet(JsonNode streamNode, String infoHash, String filename, String title) throws IOException {
        String directUrl = text(streamNode, "url");
        if (directUrl.startsWith("magnet:")) {
            return directUrl;
        }

        String displayName = filename.isEmpty() ? title : filename;
        StringBuilder magnet = new StringBuilder("magnet:?xt=urn:btih:").append(infoHash);
        if (!displayName.isEmpty()) {
            magnet.append("&dn=").append(encode(displayName));
        }
        JsonNode sources = streamNode.get("sources");
        if (sources != null && sources.isArray()) {
            for (JsonNode sourceNode : sources) {
                String source = sourceNode.asText("");
                if (source.startsWith("tracker:")) {
                    magnet.append("&tr=").append(encode(source.substring("tracker:".length())));
                }
            }
        }
        return magnet.toString();
    }

    private static String encode(String value) throws IOException {
        return URLEncoder.encode(value, "UTF-8").replace("+", "%20");
    }

    public interface Callback {
        void onSuccess(List<Stream> streams);

        void onFailure(Exception e);
    }

    public static final class Stream {
        private final String quality;
        private final Media.Torrent torrent;

        Stream(String quality, Media.Torrent torrent) {
            this.quality = quality;
            this.torrent = torrent;
        }

        public String getQuality() {
            return quality;
        }

        public Media.Torrent getTorrent() {
            return torrent;
        }
    }
}
