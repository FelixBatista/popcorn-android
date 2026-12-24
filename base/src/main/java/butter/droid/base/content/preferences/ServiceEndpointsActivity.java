package butter.droid.base.content.preferences;

import android.app.Activity;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import butter.droid.base.R;

/** Settings shared by the phone and TV interfaces. */
public class ServiceEndpointsActivity extends Activity {
    private EditText catalog;
    private EditText streams;
    private EditText anime;
    private EditText subtitleKey;
    private int padding;

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        padding = Math.round(24 * getResources().getDisplayMetrics().density);
        ScrollView scroll = new ScrollView(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(padding, padding, padding, padding);
        scroll.addView(content);
        setContentView(scroll);

        addText(content, R.string.service_endpoints_title, 24);
        addText(content, R.string.service_endpoints_description, 16);
        catalog = addInput(content, R.string.service_catalog_label, ServiceEndpoints.catalog(this));
        streams = addInput(content, R.string.service_streams_label, ServiceEndpoints.streams(this));
        anime = addInput(content, R.string.service_anime_label, ServiceEndpoints.anime(this));
        subtitleKey = addInput(content, R.string.service_subtitle_key_label, ServiceEndpoints.subtitleKey(this));
        subtitleKey.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        Button save = new Button(this);
        save.setText(R.string.service_endpoints_save);
        save.setOnClickListener(view -> save());
        content.addView(save);
        Button reset = new Button(this);
        reset.setText(R.string.service_endpoints_reset);
        reset.setOnClickListener(view -> {
            catalog.setText(ServiceEndpoints.defaultCatalog());
            streams.setText(ServiceEndpoints.defaultStreams());
            anime.setText("");
        });
        content.addView(reset);
        Button cancel = new Button(this);
        cancel.setText(android.R.string.cancel);
        cancel.setOnClickListener(view -> finish());
        content.addView(cancel);
    }

    private void addText(LinearLayout parent, int text, int size) {
        TextView label = new TextView(this);
        label.setText(text);
        label.setTextSize(size);
        label.setPadding(0, padding / 3, 0, padding / 3);
        parent.addView(label);
    }

    private EditText addInput(LinearLayout parent, int label, String value) {
        addText(parent, label, 16);
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setContentDescription(getString(label));
        input.setText(value);
        parent.addView(input);
        return input;
    }

    private void save() {
        String catalogUrl = ServiceEndpoints.normalize(catalog.getText().toString());
        String streamUrl = ServiceEndpoints.normalize(streams.getText().toString());
        String animeUrl = ServiceEndpoints.normalize(anime.getText().toString());
        if (catalogUrl == null || streamUrl == null || animeUrl == null) {
            View invalid = catalogUrl == null ? catalog : streamUrl == null ? streams : anime;
            invalid.requestFocus();
            ((EditText) invalid).setError(getString(R.string.service_endpoints_invalid));
            return;
        }
        ServiceEndpoints.save(this, catalogUrl, streamUrl, animeUrl, subtitleKey.getText().toString().trim());
        finish();
    }
}
