package butter.droid.base.torrent;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.util.Base64;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.charset.Charset;

import butter.droid.base.content.preferences.Prefs;
import butter.droid.base.utils.PrefUtils;

/**
 * Read-only URI grant provider for completed downloads. Unlike a broad
 * FileProvider external-path, it accepts only regular files contained in the
 * configured Popcorntime download root.
 */
public final class DownloadFileProvider extends ContentProvider {

    private static final String AUTHORITY_SUFFIX = ".downloads";
    private static final Charset UTF_8 = Charset.forName("UTF-8");

    public static Uri getUri(Context context, File file) {
        String encodedPath = Base64.encodeToString(file.getAbsolutePath().getBytes(UTF_8),
                Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
        return new Uri.Builder()
                .scheme("content")
                .authority(context.getPackageName() + AUTHORITY_SUFFIX)
                .appendPath(encodedPath)
                .build();
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) {
            throw new FileNotFoundException("Downloads are read-only");
        }
        File file = decodeAndValidate(uri);
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        try {
            String name = decodeAndValidate(uri).getName();
            int dot = name.lastIndexOf('.');
            String extension = dot >= 0 ? name.substring(dot + 1).toLowerCase() : "";
            String type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension);
            return type == null ? "video/*" : type;
        } catch (FileNotFoundException ignored) {
            return "application/octet-stream";
        }
    }

    private File decodeAndValidate(Uri uri) throws FileNotFoundException {
        if (uri == null || uri.getLastPathSegment() == null || getContext() == null) {
            throw new FileNotFoundException("Invalid download URI");
        }
        try {
            String path = new String(Base64.decode(uri.getLastPathSegment(),
                    Base64.URL_SAFE | Base64.NO_PADDING), UTF_8);
            File file = new File(path).getCanonicalFile();
            File root = getDownloadRoot(getContext()).getCanonicalFile();
            if (!file.isFile() || !file.getPath().startsWith(root.getPath() + File.separator)) {
                throw new FileNotFoundException("Download is outside managed storage");
            }
            return file;
        } catch (IllegalArgumentException | IOException e) {
            throw new FileNotFoundException("Invalid download URI");
        }
    }

    private static File getDownloadRoot(Context context) {
        return butter.droid.base.utils.StorageUtils.getDownloadDirectory(context);
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection,
                                  String[] selectionArgs, String sortOrder) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection,
                                String[] selectionArgs) { return 0; }
}
