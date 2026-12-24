package butter.droid.base.torrent;

import android.app.Activity;
import android.net.Uri;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

import butter.droid.base.R;

/** Copies a granted content URI to private storage for the torrent engine. */
public final class TorrentSourceResolver {
    private static final long MAX_TORRENT_BYTES = 8L * 1024 * 1024;

    private TorrentSourceResolver() {}

    public interface Callback { void onResolved(String location); }

    public static void resolve(Activity activity, Uri uri, Callback callback) {
        if (!"content".equalsIgnoreCase(uri.getScheme())) {
            callback.onResolved(uri.toString());
            return;
        }
        new Thread(() -> {
            File copy = null;
            try {
                File directory = new File(activity.getCacheDir(), "torrent-inputs");
                if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Cannot create cache");
                copy = File.createTempFile("input-", ".torrent", directory);
                try (InputStream input = activity.getContentResolver().openInputStream(uri);
                     FileOutputStream output = new FileOutputStream(copy)) {
                    if (input == null) throw new IOException("Cannot open torrent");
                    byte[] buffer = new byte[8192];
                    long size = 0;
                    int count;
                    while ((count = input.read(buffer)) != -1) {
                        size += count;
                        if (size > MAX_TORRENT_BYTES) throw new IOException("Torrent exceeds size limit");
                        output.write(buffer, 0, count);
                    }
                }
                final File result = copy;
                activity.runOnUiThread(() -> {
                    if (activity.isFinishing() || activity.isDestroyed()) result.delete();
                    else callback.onResolved(Uri.fromFile(result).toString());
                });
            } catch (IOException | SecurityException error) {
                if (copy != null) copy.delete();
                activity.runOnUiThread(() -> {
                    if (!activity.isFinishing() && !activity.isDestroyed()) {
                        Toast.makeText(activity, R.string.torrent_open_failed, Toast.LENGTH_LONG).show();
                        activity.finish();
                    }
                });
            }
        }, "torrent-import").start();
    }
}
