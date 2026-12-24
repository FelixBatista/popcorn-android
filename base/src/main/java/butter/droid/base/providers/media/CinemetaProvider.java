package butter.droid.base.providers.media;

import android.content.Context;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

import butter.droid.base.R;
import butter.droid.base.content.preferences.ServiceEndpoints;
import butter.droid.base.providers.BaseProvider;
import butter.droid.base.providers.media.models.Episode;
import butter.droid.base.providers.media.models.Genre;
import butter.droid.base.providers.media.models.Media;
import butter.droid.base.providers.media.models.Movie;
import butter.droid.base.providers.media.models.Show;
import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** Loads movie and series metadata from the Stremio Cinemeta catalog. */
public final class CinemetaProvider extends BaseProvider {

    /** Genres supported by the Cinemeta top catalogs. */
    public static List<Genre> genres(boolean movies) {
        List<Genre> genres = new ArrayList<>();
        genres.add(new Genre("all", R.string.genre_all));
        genres.add(new Genre("Action", R.string.genre_action));
        if (movies) genres.add(new Genre("Adventure", R.string.genre_adventure));
        genres.add(new Genre("Animation", R.string.genre_animation));
        if (movies) genres.add(new Genre("Biography", R.string.genre_biography));
        genres.add(new Genre("Comedy", R.string.genre_comedy));
        genres.add(new Genre("Crime", R.string.genre_crime));
        genres.add(new Genre("Documentary", R.string.genre_documentary));
        genres.add(new Genre("Drama", R.string.genre_drama));
        genres.add(new Genre("Family", R.string.genre_family));
        genres.add(new Genre("Fantasy", R.string.genre_fantasy));
        if (!movies) genres.add(new Genre("Game-Show", R.string.genre_game_show));
        genres.add(new Genre("History", R.string.genre_history));
        genres.add(new Genre("Horror", R.string.genre_horror));
        genres.add(new Genre("Mystery", R.string.genre_mystery));
        if (!movies) genres.add(new Genre("Reality-TV", R.string.genre_reality));
        genres.add(new Genre("Romance", R.string.genre_romance));
        genres.add(new Genre("Sci-Fi", R.string.genre_sci_fi));
        genres.add(new Genre("Sport", R.string.genre_sport));
        if (!movies) genres.add(new Genre("Talk-Show", R.string.genre_talk_show));
        genres.add(new Genre("Thriller", R.string.genre_thriller));
        genres.add(new Genre("War", R.string.genre_war));
        genres.add(new Genre("Western", R.string.genre_western));
        return genres;
    }

    private final Context context;

    public CinemetaProvider(Context context, OkHttpClient client, ObjectMapper mapper) {
        super(client, mapper);
        this.context = context.getApplicationContext();
    }

    public void getCatalog(boolean movies, MediaProvider.Filters filters, final Callback callback) {
        request(catalogPath(movies, filters), new ResponseParser() {
            @Override
            public ArrayList<Media> parse(JsonNode root) throws IOException {
                JsonNode metas = root == null ? null : root.get("metas");
                if (metas == null || !metas.isArray()) {
                    throw new IOException("Cinemeta returned no catalog metas");
                }
                ArrayList<Media> items = new ArrayList<>();
                for (JsonNode meta : metas) {
                    boolean movie = "movie".equalsIgnoreCase(text(meta, "type"));
                    Media item = mediaFromNode(meta, movie, false);
                    if (item != null) items.add(item);
                }
                sortCatalog(items, filters);
                return items;
            }
        }, callback);
    }

    static String catalogPath(boolean movies, MediaProvider.Filters filters) {
        String type = movies ? "movie" : "series";
        StringBuilder path = new StringBuilder("catalog/").append(type).append("/top");
        String keywords = filters == null ? null : filters.getKeywords();
        String genre = filters == null ? null : filters.getGenre();
        List<String> extras = new ArrayList<>();
        if (keywords != null && !keywords.trim().isEmpty()) {
            extras.add("search=" + encode(keywords.trim()));
        } else if (genre != null && !genre.trim().isEmpty() && !"all".equalsIgnoreCase(genre)) {
            extras.add("genre=" + encode(catalogGenre(genre)));
        }
        Integer page = filters == null ? null : filters.getPage();
        if (page != null && page > 1) {
            extras.add("skip=" + ((page - 1) * 50));
        }
        for (int i = 0; i < extras.size(); i++) {
            path.append(i == 0 ? '/' : '&').append(extras.get(i));
        }
        return path.append(".json").toString();
    }

    private static String catalogGenre(String genre) {
        // The genre picker already supplies the exact catalog names.
        if (genre.equals("Sci-Fi") || genre.equals("Game-Show")
                || genre.equals("Reality-TV") || genre.equals("Talk-Show")) return genre;
        String normalized = genre.trim().toLowerCase(java.util.Locale.US);
        if (normalized.equals("science-fiction") || normalized.equals("sci-fi")) return "Sci-Fi";
        if (normalized.equals("sports")) return "Sport";
        return normalized.isEmpty() ? normalized
                : Character.toUpperCase(normalized.charAt(0)) + normalized.substring(1);
    }

    public void getMovie(String imdbId, final Callback callback) {
        getMeta("movie", imdbId, callback);
    }

    public void getShow(String imdbId, final Callback callback) {
        getMeta("series", imdbId, callback);
    }

    private void getMeta(String type, String imdbId, final Callback callback) {
        if (imdbId == null || imdbId.trim().isEmpty()) {
            callback.onFailure(new IOException("Missing Cinemeta id"));
            return;
        }
        request("meta/" + type + "/" + encode(imdbId.trim()) + ".json", new ResponseParser() {
            @Override
            public ArrayList<Media> parse(JsonNode root) throws IOException {
                JsonNode meta = root == null ? null : root.get("meta");
                Media item = mediaFromNode(meta, "movie".equalsIgnoreCase(text(meta, "type")), true);
                if (item == null) {
                    throw new IOException("Cinemeta returned no metadata");
                }
                ArrayList<Media> items = new ArrayList<>();
                items.add(item);
                return items;
            }
        }, callback);
    }

    private void request(String path, final ResponseParser parser, final Callback callback) {
        HttpUrl baseUrl = HttpUrl.parse(ServiceEndpoints.catalog(context));
        if (baseUrl == null) {
            callback.onFailure(new IOException("Invalid Cinemeta URL"));
            return;
        }
        HttpUrl url = HttpUrl.parse(baseUrl.toString() + path);
        if (url == null) {
            callback.onFailure(new IOException("Invalid Cinemeta endpoint"));
            return;
        }
        enqueue(new Request.Builder().url(url).build(), new okhttp3.Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                callback.onFailure(e);
            }

            @Override
            public void onResponse(Call call, Response response) {
                try {
                    if (!response.isSuccessful() || response.body() == null) {
                        callback.onFailure(new IOException("Cinemeta returned HTTP " + response.code()));
                        return;
                    }
                    callback.onSuccess(parser.parse(mapper.readTree(response.body().string())));
                } catch (Exception e) {
                    callback.onFailure(e instanceof IOException ? (IOException) e : new IOException(e));
                } finally {
                    response.close();
                }
            }
        });
    }

    private static Media mediaFromNode(JsonNode node, boolean movie, boolean includeEpisodes) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (movie) {
            Movie item = new Movie();
            item.videoId = item.imdbId = first(node, "imdb_id", "id");
            item.title = first(node, "name", "title");
            item.year = first(node, "year", "releaseInfo");
            item.genre = genres(node);
            item.rating = rating(node);
            item.synopsis = first(node, "description", "overview");
            item.runtime = text(node, "runtime");
            item.image = text(node, "poster");
            item.fullImage = largerPoster(item.image);
            item.headerImage = text(node, "background");
            item.trailer = trailer(node);
            return item.videoId.isEmpty() ? null : item;
        }

        Show item = new Show();
        item.videoId = item.imdbId = first(node, "imdb_id", "id");
        item.tvdbId = text(node, "tvdb_id");
        item.title = first(node, "name", "title");
        item.year = first(node, "year", "releaseInfo");
        item.genre = genres(node);
        item.rating = rating(node);
        item.synopsis = first(node, "description", "overview");
        item.runtime = text(node, "runtime");
        item.image = text(node, "poster");
        item.fullImage = largerPoster(item.image);
        item.headerImage = text(node, "background");
        item.seasons = maxSeason(node.get("videos"));
        String status = text(node, "status");
        if (status.equalsIgnoreCase("ended")) {
            item.status = Show.Status.ENDED;
        } else if (status.toLowerCase().contains("cancel")) {
            item.status = Show.Status.CANCELED;
        } else if (!status.isEmpty()) {
            item.status = Show.Status.CONTINUING;
        }
        if (includeEpisodes) {
            populateEpisodes(item, node.get("videos"));
        }
        return item.videoId.isEmpty() ? null : item;
    }

    private static void populateEpisodes(Show show, JsonNode videos) {
        if (videos == null || !videos.isArray()) {
            return;
        }
        for (JsonNode video : videos) {
            int season = number(video, "season");
            int episodeNumber = number(video, "episode", "number");
            if (season <= 0 || episodeNumber <= 0) {
                continue;
            }
            Episode episode = new Episode();
            episode.showName = show.title;
            episode.imdbId = show.imdbId;
            episode.videoId = first(video, "id");
            episode.title = first(video, "name", "title");
            episode.overview = first(video, "description", "overview");
            episode.season = season;
            episode.episode = episodeNumber;
            episode.image = text(video, "thumbnail");
            episode.fullImage = episode.image;
            episode.headerImage = show.headerImage;
            episode.aired = 0;
            show.episodes.add(episode);
        }
    }

    private static int maxSeason(JsonNode videos) {
        int max = 0;
        if (videos != null && videos.isArray()) {
            for (JsonNode video : videos) {
                max = Math.max(max, number(video, "season"));
            }
        }
        return max;
    }

    /** Cinemeta's top feed supplies ranking; apply the remaining local sorts. */
    private static void sortCatalog(ArrayList<Media> items, MediaProvider.Filters filters) {
        if (filters == null || filters.getSort() == null) {
            return;
        }
        final MediaProvider.Filters.Sort sort = filters.getSort();
        if (sort == MediaProvider.Filters.Sort.POPULARITY
                || sort == MediaProvider.Filters.Sort.TRENDING) {
            return;
        }
        Collections.sort(items, new Comparator<Media>() {
            @Override
            public int compare(Media left, Media right) {
                int result;
                if (sort == MediaProvider.Filters.Sort.ALPHABET) {
                    result = safe(left.title).compareToIgnoreCase(safe(right.title));
                    return filters.getOrder() == MediaProvider.Filters.Order.ASC ? result : -result;
                }
                if (sort == MediaProvider.Filters.Sort.RATING) {
                    result = Float.compare(ratingNumber(right.rating), ratingNumber(left.rating));
                } else {
                    result = Integer.compare(yearNumber(right.year), yearNumber(left.year));
                }
                return filters.getOrder() == MediaProvider.Filters.Order.ASC ? -result : result;
            }
        });
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    private static int yearNumber(String value) {
        if (value == null) {
            return 0;
        }
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("\\d{4}").matcher(value);
        if (!matcher.find()) {
            return 0;
        }
        try {
            return Integer.parseInt(matcher.group());
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private static float ratingNumber(String value) {
        if (value == null) {
            return -1f;
        }
        try {
            return Float.parseFloat(value);
        } catch (NumberFormatException ignored) {
            return -1f;
        }
    }

    private static String rating(JsonNode node) {
        String value = text(node, "imdbRating");
        return value.isEmpty() ? "-1" : value;
    }

    private static String genres(JsonNode node) {
        JsonNode values = node.get("genres");
        if (values == null || !values.isArray()) {
            values = node.get("genre");
        }
        StringBuilder result = new StringBuilder();
        if (values != null && values.isArray()) {
            for (JsonNode value : values) {
                String genre = value.asText("").trim();
                if (!genre.isEmpty()) {
                    if (result.length() > 0) {
                        result.append(", ");
                    }
                    result.append(genre);
                }
            }
        }
        return result.toString();
    }

    private static String trailer(JsonNode node) {
        JsonNode trailers = node.get("trailerStreams");
        if (trailers != null && trailers.isArray() && trailers.size() > 0) {
            String id = text(trailers.get(0), "ytId");
            if (!id.isEmpty()) {
                return "https://www.youtube.com/watch?v=" + id;
            }
        }
        trailers = node.get("trailers");
        if (trailers != null && trailers.isArray() && trailers.size() > 0) {
            String id = text(trailers.get(0), "source");
            if (!id.isEmpty()) {
                return "https://www.youtube.com/watch?v=" + id;
            }
        }
        return "";
    }

    private static String largerPoster(String poster) {
        return poster == null ? "" : poster.replace("/small/", "/medium/");
    }

    private static int number(JsonNode node, String... fields) {
        for (String field : fields) {
            JsonNode value = node == null ? null : node.get(field);
            if (value != null && value.isNumber()) {
                return value.asInt();
            }
            if (value != null) {
                try {
                    return Integer.parseInt(value.asText());
                } catch (NumberFormatException ignored) {
                    // Try the next field.
                }
            }
        }
        return 0;
    }

    private static String first(JsonNode node, String... fields) {
        for (String field : fields) {
            String value = text(node, field);
            if (!value.isEmpty()) {
                return value;
            }
        }
        return "";
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value == null || value.isNull() ? "" : value.asText("").trim();
    }

    private static String encode(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8").replace("+", "%20");
        } catch (Exception e) {
            return value.replace(" ", "%20");
        }
    }

    private interface ResponseParser {
        ArrayList<Media> parse(JsonNode root) throws IOException;
    }

    public interface Callback {
        void onSuccess(ArrayList<Media> items);

        void onFailure(Exception e);
    }
}
