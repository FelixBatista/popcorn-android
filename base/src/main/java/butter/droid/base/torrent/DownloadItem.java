/*
 * This file is part of Butter.
 *
 * Butter is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package butter.droid.base.torrent;

import android.text.TextUtils;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashMap;

import butter.droid.base.providers.media.models.Episode;
import butter.droid.base.providers.media.models.Media;
import butter.droid.base.providers.media.models.Movie;
import butter.droid.base.providers.media.models.Show;

/** Persistent metadata for one selected torrent file. */
public final class DownloadItem {
    public static final String QUEUED = "queued";
    public static final String DOWNLOADING = "downloading";
    public static final String PAUSED = "paused";
    public static final String COMPLETED = "completed";
    public static final String ERROR = "error";

    private final String id;
    private final String title;
    private final String videoId;
    private final String image;
    private final String headerImage;
    private final String torrentUrl;
    private final String torrentFile;
    private final String quality;
    private final String source;
    private final long sizeBytes;
    private final long createdAt;

    private String status;
    /** Dedicated queue directory for new downloads; legacy entries may use the shared root. */
    private String storageDirectory = "";
    private String filePath = "";
    private float progress;
    private int seeds;
    private int speed;
    private String error = "";
    private boolean episode;
    private String showId = "";
    private String showName = "";
    private int season;
    private int episodeNumber;
    private String subtitleLanguage = "";
    private String subtitleUrl = "";

    private DownloadItem(String id, String title, String videoId, String image, String headerImage,
                         String torrentUrl, String torrentFile, String quality, String source,
                         long sizeBytes, long createdAt) {
        this.id = id;
        this.title = title;
        this.videoId = videoId;
        this.image = image;
        this.headerImage = headerImage;
        this.torrentUrl = torrentUrl;
        this.torrentFile = torrentFile;
        this.quality = quality;
        this.source = source;
        this.sizeBytes = sizeBytes;
        this.createdAt = createdAt;
        this.status = QUEUED;
    }

    public static DownloadItem fromStreamInfo(StreamInfo info, Media.Torrent torrent) {
        Media media = info.getMedia();
        String title = info.getTitle();
        if (TextUtils.isEmpty(title)) {
            title = torrent.getName();
        }
        String quality = TextUtils.isEmpty(torrent.getQuality()) ? info.getQuality() : torrent.getQuality();
        String id = torrent.getUrl() + "\n" + torrent.getFile() + "\n" + quality;
        DownloadItem item = new DownloadItem(id, title, media == null ? "" : media.videoId,
                media == null ? "" : media.image,
                media == null ? "" : media.headerImage,
                torrent.getUrl(), torrent.getFile(), quality,
                torrent.getSource(), torrent.getSizeBytes(), System.currentTimeMillis());
        item.subtitleLanguage = info.getSubtitleLanguage() == null ? "" : info.getSubtitleLanguage();
        if (media != null && media.subtitles != null && !item.subtitleLanguage.isEmpty()) {
            String source = media.subtitles.get(item.subtitleLanguage);
            item.subtitleUrl = source == null ? "" : source;
        }
        if (media instanceof Episode) {
            Episode episode = (Episode) media;
            item.episode = true;
            item.showId = episode.imdbId == null ? "" : episode.imdbId;
            item.showName = episode.showName == null ? "" : episode.showName;
            item.season = episode.season;
            item.episodeNumber = episode.episode;
        }
        return item;
    }

    public static DownloadItem fromJson(JSONObject json) {
        DownloadItem item = new DownloadItem(
                json.optString("id", ""),
                json.optString("title", ""),
                json.optString("videoId", ""),
                json.optString("image", ""),
                json.optString("headerImage", ""),
                json.optString("torrentUrl", ""),
                json.optString("torrentFile", ""),
                json.optString("quality", ""),
                json.optString("source", ""),
                json.optLong("sizeBytes", 0L),
                json.optLong("createdAt", System.currentTimeMillis()));
        item.status = json.optString("status", QUEUED);
        item.storageDirectory = json.optString("storageDirectory", "");
        item.filePath = json.optString("filePath", "");
        item.progress = (float) json.optDouble("progress", 0d);
        item.seeds = json.optInt("seeds", 0);
        item.speed = json.optInt("speed", 0);
        item.error = json.optString("error", "");
        item.episode = json.optBoolean("episode", false);
        item.showId = json.optString("showId", "");
        item.showName = json.optString("showName", "");
        item.season = json.optInt("season", 0);
        item.episodeNumber = json.optInt("episodeNumber", 0);
        item.subtitleLanguage = json.optString("subtitleLanguage", "");
        item.subtitleUrl = json.optString("subtitleUrl", "");
        return item;
    }

    public JSONObject toJson() {
        JSONObject json = new JSONObject();
        try {
            json.put("id", id);
            json.put("title", title);
            json.put("videoId", videoId);
            json.put("image", image);
            json.put("headerImage", headerImage);
            json.put("torrentUrl", torrentUrl);
            json.put("torrentFile", torrentFile);
            json.put("quality", quality);
            json.put("source", source);
            json.put("sizeBytes", sizeBytes);
            json.put("createdAt", createdAt);
            json.put("status", status);
            json.put("storageDirectory", storageDirectory);
            json.put("filePath", filePath);
            json.put("progress", progress);
            json.put("seeds", seeds);
            json.put("speed", speed);
            json.put("error", error);
            json.put("episode", episode);
            json.put("showId", showId);
            json.put("showName", showName);
            json.put("season", season);
            json.put("episodeNumber", episodeNumber);
            json.put("subtitleLanguage", subtitleLanguage);
            json.put("subtitleUrl", subtitleUrl);
        } catch (JSONException ignored) {
            // All values above are primitive or non-null strings.
        }
        return json;
    }

    public String getId() { return id; }
    public String getTitle() { return title; }
    public String getVideoId() { return videoId; }
    public String getImage() { return image; }
    public String getHeaderImage() { return headerImage; }
    public String getTorrentUrl() { return torrentUrl; }
    public String getTorrentFile() { return torrentFile; }
    public String getQuality() { return quality; }
    public String getSource() { return source; }
    public long getSizeBytes() { return sizeBytes; }
    public long getCreatedAt() { return createdAt; }
    public String getStatus() { return status; }
    public String getStorageDirectory() { return storageDirectory; }
    public String getFilePath() { return filePath; }
    public float getProgress() { return progress; }
    public int getSeeds() { return seeds; }
    public int getSpeed() { return speed; }
    public String getError() { return error; }

    public void setStatus(String status) { this.status = status; }
    public void setStorageDirectory(String storageDirectory) {
        this.storageDirectory = storageDirectory == null ? "" : storageDirectory;
    }
    public void setFilePath(String filePath) { this.filePath = filePath == null ? "" : filePath; }
    public void setProgress(float progress) { this.progress = Math.max(0f, Math.min(100f, progress)); }
    public void setSeeds(int seeds) { this.seeds = seeds; }
    public void setSpeed(int speed) { this.speed = speed; }
    public void setError(String error) { this.error = error == null ? "" : error; }

    public boolean isFinishedFileAvailable() {
        return COMPLETED.equals(status) && !TextUtils.isEmpty(filePath)
                && new java.io.File(filePath).isFile();
    }

    public StreamInfo toStreamInfo(String videoLocation) {
        Media media;
        Show show = null;
        if (episode) {
            Episode restoredEpisode = new Episode();
            restoredEpisode.videoId = videoId;
            restoredEpisode.imdbId = showId;
            restoredEpisode.showName = showName;
            restoredEpisode.title = title;
            restoredEpisode.image = image;
            restoredEpisode.headerImage = headerImage;
            restoredEpisode.season = season;
            restoredEpisode.episode = episodeNumber;
            media = restoredEpisode;

            show = new Show();
            show.videoId = showId;
            show.imdbId = showId;
            show.title = showName;
            show.image = image;
            show.headerImage = headerImage;
        } else {
            Movie restoredMovie = new Movie();
            restoredMovie.videoId = videoId;
            restoredMovie.imdbId = videoId;
            restoredMovie.title = title;
            restoredMovie.image = image;
            restoredMovie.headerImage = headerImage;
            media = restoredMovie;
        }
        if (!subtitleLanguage.isEmpty() && !subtitleUrl.isEmpty()) {
            media.subtitles = new HashMap<>();
            media.subtitles.put(subtitleLanguage, subtitleUrl);
        }
        return new StreamInfo(media, show, torrentUrl, torrentFile,
                subtitleLanguage.isEmpty() ? null : subtitleLanguage, quality, videoLocation);
    }
}
