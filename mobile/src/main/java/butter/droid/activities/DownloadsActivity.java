package butter.droid.activities;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.MenuItem;
import android.widget.ArrayAdapter;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.widget.Toolbar;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import butter.droid.R;
import butter.droid.activities.base.TorrentBaseActivity;
import butter.droid.adapters.DownloadAdapter;
import butter.droid.base.content.preferences.DefaultPlayer;
import butter.droid.base.torrent.DownloadFileProvider;
import butter.droid.base.torrent.DownloadItem;
import butter.droid.base.torrent.TorrentService;
import butter.droid.base.utils.PlaybackResumeStore;
import butter.droid.utils.ToolbarUtils;
import butterknife.BindView;

public class DownloadsActivity extends TorrentBaseActivity
        implements TorrentService.DownloadListener, DownloadAdapter.Callback {

    @BindView(R.id.toolbar)
    Toolbar toolbar;
    @BindView(R.id.download_list)
    RecyclerView downloadList;
    @BindView(R.id.download_empty)
    TextView empty;
    @BindView(R.id.download_quality_filter)
    Spinner qualityFilter;

    private DownloadAdapter adapter;
    private List<DownloadItem> allDownloads = new ArrayList<>();

    public static Intent getIntent(Context context) {
        return new Intent(context, DownloadsActivity.class);
    }

    public static Intent startActivity(Activity activity) {
        Intent intent = getIntent(activity);
        activity.startActivity(intent);
        return intent;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        initializeLayout(R.layout.activity_downloads);
        setSupportActionBar(toolbar);
        setTitle(R.string.downloads);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }
        ToolbarUtils.updateToolbarHeight(this, toolbar);

        adapter = new DownloadAdapter(this, this);
        qualityFilter.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, android.view.View view, int position, long id) {
                applyFilter();
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) {
                applyFilter();
            }
        });
        downloadList.setLayoutManager(new LinearLayoutManager(this));
        downloadList.setAdapter(adapter);
    }

    @Override
    public void onTorrentServiceConnected() {
        mService.addDownloadListener(this);
        refreshDownloads();
    }

    @Override
    public void onTorrentServiceDisconnected() {
        if (mService != null) {
            mService.removeDownloadListener(this);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshDownloads();
    }

    @Override
    protected void onStop() {
        if (mService != null) {
            mService.removeDownloadListener(this);
        }
        super.onStop();
    }

    private void refreshDownloads() {
        if (mService == null || adapter == null) {
            return;
        }
        allDownloads = mService.getDownloads();
        String selected = qualityFilter.getSelectedItem() == null
                ? getString(R.string.stream_quality_all)
                : qualityFilter.getSelectedItem().toString();
        ArrayList<String> qualities = new ArrayList<>();
        qualities.add(getString(R.string.stream_quality_all));
        for (DownloadItem item : allDownloads) {
            if (!item.getQuality().isEmpty() && !qualities.contains(item.getQuality())) {
                qualities.add(item.getQuality());
            }
        }
        ArrayAdapter<String> qualityAdapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, qualities);
        qualityAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        qualityFilter.setAdapter(qualityAdapter);
        int selectedIndex = qualities.indexOf(selected);
        qualityFilter.setSelection(selectedIndex < 0 ? 0 : selectedIndex);
        applyFilter();
    }

    private void applyFilter() {
        if (adapter == null || qualityFilter == null) {
            return;
        }
        String selected = qualityFilter.getSelectedItem() == null
                ? getString(R.string.stream_quality_all)
                : qualityFilter.getSelectedItem().toString();
        ArrayList<DownloadItem> visible = new ArrayList<>();
        for (DownloadItem item : allDownloads) {
            if (getString(R.string.stream_quality_all).equals(selected)
                    || selected.equals(item.getQuality())) {
                visible.add(item);
            }
        }
        adapter.setItems(visible);
        empty.setVisibility(visible.isEmpty() ? android.view.View.VISIBLE : android.view.View.GONE);
    }

    @Override
    public void onDownloadsChanged() {
        refreshDownloads();
    }

    @Override
    public void play(DownloadItem item) {
        if (item.isFinishedFileAvailable()) {
            String fileLocation = Uri.fromFile(new File(item.getFilePath())).toString();
            butter.droid.base.torrent.StreamInfo info = item.toStreamInfo(fileLocation);
            Uri contentUri = DownloadFileProvider.getUri(this, new File(item.getFilePath()));
            // HDMI requires PopcornTV's Presentation-aware embedded player.
            // Otherwise respect the player explicitly selected in Preferences.
            if (DefaultPlayer.hasExternalDisplay(this)
                    || !DefaultPlayer.start(DefaultPlayer.createIntent(info, contentUri.toString()))) {
                VideoPlayerActivity.startActivity(this, info, PlaybackResumeStore.get(this, info));
            }
            return;
        }
        if (mService == null || !mService.claimDownloadForPlayback(item.getId())) {
            Toast.makeText(this, R.string.download_waiting_for_turn, Toast.LENGTH_SHORT).show();
            return;
        }
        StreamLoadingActivity.startActivity(this, item.toStreamInfo(null));
    }

    @Override
    public void pause(DownloadItem item) {
        if (mService != null) {
            mService.pauseDownload(item.getId());
        }
    }

    @Override
    public void resume(DownloadItem item) {
        if (mService != null) {
            mService.resumeDownload(item.getId());
        }
    }

    @Override
    public void cancel(DownloadItem item) {
        if (mService != null) {
            mService.cancelDownload(item.getId());
        }
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }
}
