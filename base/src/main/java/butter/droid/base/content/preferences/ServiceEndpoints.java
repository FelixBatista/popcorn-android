package butter.droid.base.content.preferences;

import android.content.Context;
import android.content.SharedPreferences;

import butter.droid.base.BuildConfig;
import okhttp3.HttpUrl;

/** Stores the HTTPS catalog and stream resolver endpoints chosen by the user. */
public final class ServiceEndpoints {
    private static final String STORE = "service_endpoints";
    private static final String CATALOG = "catalog";
    private static final String STREAMS = "streams";
    private static final String ANIME = "anime";
    private static final String SUBTITLE_KEY = "subtitle_api_key";

    private ServiceEndpoints() {}

    public static String defaultCatalog() { return BuildConfig.CINEMETA_URL; }
    public static String defaultStreams() { return BuildConfig.TORRENTIO_URL; }

    public static String catalog(Context context) {
        return preferences(context).getString(CATALOG, defaultCatalog());
    }

    public static String streams(Context context) {
        return preferences(context).getString(STREAMS, defaultStreams());
    }

    public static String subtitleKey(Context context) {
        return preferences(context).getString(SUBTITLE_KEY, "");
    }

    public static String anime(Context context) {
        return preferences(context).getString(ANIME, "");
    }

    public static void save(Context context, String catalog, String streams, String anime, String subtitleKey) {
        preferences(context).edit().putString(CATALOG, catalog).putString(STREAMS, streams)
                .putString(ANIME, anime).putString(SUBTITLE_KEY, subtitleKey).apply();
    }

    /** Empty values disable a service. Reject credentials, queries and fragments. */
    public static String normalize(String value) {
        if (value == null || value.trim().isEmpty()) return "";
        HttpUrl url = HttpUrl.parse(value.trim());
        if (url == null || !url.isHttps() || !url.username().isEmpty()
                || !url.password().isEmpty() || url.query() != null || url.fragment() != null) {
            return null;
        }
        String result = url.toString();
        return result.endsWith("/") ? result : result + "/";
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(STORE, Context.MODE_PRIVATE);
    }
}
