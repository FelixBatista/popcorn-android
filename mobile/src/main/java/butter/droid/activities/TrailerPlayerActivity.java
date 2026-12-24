package butter.droid.activities;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

import butter.droid.base.manager.youtube.YouTubeManager;
import butter.droid.base.providers.media.models.Media;

/** Opens a user-selected YouTube video in an installed app or browser. */
public class TrailerPlayerActivity extends Activity {
    public static final String LOCATION = "stream_url";
    public static final String DATA = "video_data";

    public static Intent startActivity(Activity activity, String url, Media media) {
        Intent intent = new Intent(activity, TrailerPlayerActivity.class);
        intent.putExtra(DATA, media);
        intent.putExtra(LOCATION, url);
        activity.startActivity(intent);
        return intent;
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state == null) new YouTubeManager().openVideo(this, getIntent().getStringExtra(LOCATION));
        finish();
    }
}
