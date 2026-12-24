package butter.droid.base.manager.youtube;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.regex.Pattern;

import javax.inject.Inject;

import butter.droid.base.R;

/** Validates YouTube links and opens trailers with an installed video app or browser. */
public class YouTubeManager {
    private static final Pattern VIDEO_ID = Pattern.compile("[A-Za-z0-9_-]{11}");

    @Inject
    public YouTubeManager() {}

    public boolean isYouTubeUrl(String url) {
        return !getYouTubeVideoId(url).isEmpty();
    }

    public String getYouTubeVideoId(String url) {
        if (url == null) return "";
        try {
            URI uri = new URI(url.trim());
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null || (!scheme.equalsIgnoreCase("https") && !scheme.equalsIgnoreCase("http"))
                    || host == null || uri.getUserInfo() != null) return "";
            host = host.toLowerCase(Locale.ROOT);
            String path = uri.getPath();
            String id = "";
            if ("youtu.be".equals(host)) {
                if (path != null && path.startsWith("/")) id = path.substring(1);
            } else if ("youtube.com".equals(host) || "www.youtube.com".equals(host)
                    || "m.youtube.com".equals(host) || "www.youtube-nocookie.com".equals(host)) {
                if ("/watch".equals(path) && uri.getRawQuery() != null) {
                    for (String part : uri.getRawQuery().split("&")) {
                        if (part.startsWith("v=")) {
                            id = part.substring(2);
                            break;
                        }
                    }
                } else if (path != null && (path.startsWith("/embed/") || path.startsWith("/shorts/")
                        || path.startsWith("/live/") || path.startsWith("/v/"))) {
                    id = path.substring(path.lastIndexOf('/') + 1);
                }
            }
            return VIDEO_ID.matcher(id).matches() ? id : "";
        } catch (URISyntaxException ignored) {
            return "";
        }
    }

    public void openVideo(Context context, String url) {
        String id = getYouTubeVideoId(url);
        if (!id.isEmpty()) {
            try {
                context.startActivity(new Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://www.youtube.com/watch?v=" + id)));
                return;
            } catch (ActivityNotFoundException ignored) {
                // Some TV launchers have no browser or YouTube app.
            }
        }
        Toast.makeText(context, R.string.youtube_open_failed, Toast.LENGTH_LONG).show();
    }
}
