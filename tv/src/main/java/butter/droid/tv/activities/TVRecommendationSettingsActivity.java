package butter.droid.tv.activities;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.core.app.NotificationManagerCompat;
import butter.droid.tv.R;
import butter.droid.tv.service.RecommendationScheduler;

public class TVRecommendationSettingsActivity extends Activity {
    private Button toggle;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        int padding = Math.round(32 * getResources().getDisplayMetrics().density);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(padding, padding, padding, padding);
        TextView description = new TextView(this);
        description.setText(R.string.tv_recommendations_summary);
        description.setTextSize(20);
        layout.addView(description);
        toggle = new Button(this);
        toggle.setOnClickListener(view -> toggleRecommendations());
        layout.addView(toggle);
        setContentView(layout);
        updateButton();
    }

    private void toggleRecommendations() {
        if (RecommendationScheduler.isEnabled(this)) {
            RecommendationScheduler.setEnabled(this, false);
            updateButton();
        } else if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        } else if (NotificationManagerCompat.from(this).areNotificationsEnabled()) {
            RecommendationScheduler.setEnabled(this, true);
            updateButton();
        } else {
            Toast.makeText(this, R.string.tv_recommendations_permission, Toast.LENGTH_LONG).show();
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == 1 && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            RecommendationScheduler.setEnabled(this, true);
            updateButton();
        } else {
            Toast.makeText(this, R.string.tv_recommendations_permission, Toast.LENGTH_LONG).show();
        }
    }

    private void updateButton() {
        toggle.setText(RecommendationScheduler.isEnabled(this) ? R.string.tv_recommendations_disable : R.string.tv_recommendations_enable);
    }
}
