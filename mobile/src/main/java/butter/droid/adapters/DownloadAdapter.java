package butter.droid.adapters;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import butter.droid.R;
import butter.droid.base.torrent.DownloadItem;
import butterknife.BindView;
import butterknife.ButterKnife;

public class DownloadAdapter extends RecyclerView.Adapter<DownloadAdapter.Holder> {
    public interface Callback {
        void play(DownloadItem item);
        void pause(DownloadItem item);
        void resume(DownloadItem item);
        void cancel(DownloadItem item);
    }

    private final LayoutInflater inflater;
    private final Callback callback;
    private List<DownloadItem> items = new ArrayList<>();

    public DownloadAdapter(Context context, Callback callback) {
        inflater = LayoutInflater.from(context);
        this.callback = callback;
    }

    public void setItems(List<DownloadItem> items) {
        this.items = items == null ? new ArrayList<DownloadItem>() : items;
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new Holder(inflater.inflate(R.layout.list_download_item, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        final DownloadItem item = items.get(position);
        holder.title.setText(item.getTitle());
        holder.metadata.setText(metadata(item));
        holder.progress.setProgress(Math.round(item.getProgress()));
        holder.actions.removeAllViews();

        Button play = button(holder.actions, R.string.play);
        play.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                callback.play(item);
            }
        });

        if (DownloadItem.DOWNLOADING.equals(item.getStatus())
                || DownloadItem.QUEUED.equals(item.getStatus())) {
            Button pause = button(holder.actions, R.string.pause);
            pause.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    callback.pause(item);
                }
            });
        } else if (DownloadItem.PAUSED.equals(item.getStatus())
                || DownloadItem.ERROR.equals(item.getStatus())) {
            Button resume = button(holder.actions, R.string.resume);
            resume.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    callback.resume(item);
                }
            });
        }

        Button cancel = button(holder.actions, R.string.cancel);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                callback.cancel(item);
            }
        });
        holder.itemView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                callback.play(item);
            }
        });
    }

    private Button button(LinearLayout parent, int text) {
        Button button = new Button(parent.getContext());
        button.setText(text);
        parent.addView(button, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return button;
    }

    private String metadata(DownloadItem item) {
        String status;
        if (DownloadItem.COMPLETED.equals(item.getStatus())) {
            status = item.getProgress() >= 100f ? "Complete" : "Completed";
        } else if (DownloadItem.DOWNLOADING.equals(item.getStatus())) {
            status = String.format(Locale.US, "Downloading %.1f%%", item.getProgress());
        } else if (DownloadItem.PAUSED.equals(item.getStatus())) {
            status = String.format(Locale.US, "Paused %.1f%%", item.getProgress());
        } else if (DownloadItem.ERROR.equals(item.getStatus())) {
            status = "Error";
        } else {
            status = "Queued";
        }
        String quality = item.getQuality().isEmpty() ? "Stream" : item.getQuality();
        String source = item.getSource().isEmpty() ? "Torrentio" : item.getSource();
        return quality + " • " + status + " • " + source;
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class Holder extends RecyclerView.ViewHolder {
        @BindView(R.id.download_title)
        TextView title;
        @BindView(R.id.download_metadata)
        TextView metadata;
        @BindView(R.id.download_progress)
        ProgressBar progress;
        @BindView(R.id.download_actions)
        LinearLayout actions;

        Holder(View itemView) {
            super(itemView);
            ButterKnife.bind(this, itemView);
        }
    }
}
