/*
 * This file is part of Popcorn Time.
 *
 * Popcorn Time is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Popcorn Time is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with Popcorn Time. If not, see <http://www.gnu.org/licenses/>.
 */

package butter.droid.base.providers.media;

import android.content.Context;

import androidx.annotation.Nullable;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import butter.droid.base.BuildConfig;
import butter.droid.base.ButterApplication;
import butter.droid.base.R;
import butter.droid.base.manager.updater.DhtManager;
import butter.droid.base.providers.media.models.Episode;
import butter.droid.base.providers.media.models.Genre;
import butter.droid.base.providers.media.models.Media;
import butter.droid.base.providers.media.models.Show;
import butter.droid.base.providers.media.response.TVDetailsReponse;
import butter.droid.base.providers.media.response.TVResponse;
import butter.droid.base.providers.media.response.models.shows.ShowDetails;
import butter.droid.base.providers.subs.SubsProvider;
import okhttp3.OkHttpClient;

public class TVProvider extends MediaProvider {

    private final CinemetaProvider cinemetaProvider;
    private final TorrentioProvider torrentioProvider;

    public TVProvider(Context context, OkHttpClient client, ObjectMapper mapper, DhtManager dhtManager, @Nullable SubsProvider subsProvider) {
        super(context, client, mapper, dhtManager, subsProvider, BuildConfig.TV_URLS, "shows/", "show/", 0);
        cinemetaProvider = new CinemetaProvider(context, client, mapper);
        torrentioProvider = new TorrentioProvider(context, client, mapper);
    }

    @Override
    public void getList(final ArrayList<Media> existingList, final Filters filters, final Callback callback) {
        cinemetaProvider.getCatalog(false, filters, new CinemetaProvider.Callback() {
            @Override
            public void onSuccess(ArrayList<Media> items) {
                ArrayList<Media> result = existingList == null ? new ArrayList<Media>() : new ArrayList<>(existingList);
                result.addAll(items);
                callback.onSuccess(filters, result);
            }

            @Override
            public void onFailure(Exception e) {
                callback.onFailure(e);
            }
        });
    }

    @Override
    public void getDetail(final ArrayList<Media> currentList, final Integer index, final Callback callback) {
        getDetail(currentList, index, callback, true);
    }

    /**
     * Loads mobile show metadata without resolving every episode through
     * Torrentio. The selected episode is enriched only when its dialog opens.
     */
    public void getDetailMetadata(final ArrayList<Media> currentList, final Integer index,
                                  final Callback callback) {
        getDetail(currentList, index, callback, false);
    }

    private void getDetail(final ArrayList<Media> currentList, final Integer index,
                           final Callback callback, final boolean enrichAllEpisodes) {
        if (currentList == null || index == null || index < 0 || index >= currentList.size()) {
            callback.onFailure(new IOException("Invalid show detail selection"));
            return;
        }
        cinemetaProvider.getShow(currentList.get(index).videoId, new CinemetaProvider.Callback() {
            @Override
            public void onSuccess(ArrayList<Media> items) {
                if (enrichAllEpisodes) {
                    enrichDetails(items, callback);
                } else {
                    callback.onSuccess(null, items);
                }
            }

            @Override
            public void onFailure(Exception e) {
                callback.onFailure(e);
            }
        });
    }

    public void getEpisodeStreams(final Show show, final Episode episode,
                                  final EpisodeStreamsCallback callback) {
        if (show == null || episode == null || show.imdbId == null || show.imdbId.isEmpty()
                || episode.season <= 0 || episode.episode <= 0) {
            callback.onFailure(new IOException("Missing episode stream identity"));
            return;
        }
        torrentioProvider.getEpisodeStreams(show.imdbId, episode.season, episode.episode,
                new TorrentioProvider.Callback() {
                    @Override
                    public void onSuccess(List<TorrentioProvider.Stream> streams) {
                        Map<String, Media.Torrent> torrents = new LinkedHashMap<>();
                        for (TorrentioProvider.Stream stream : streams) {
                            torrents.put(stream.getQuality(), stream.getTorrent());
                        }
                        if (torrents.isEmpty()) {
                            callback.onFailure(new IOException("Torrentio returned no episode streams"));
                            return;
                        }
                        episode.torrents.clear();
                        episode.torrents.putAll(torrents);
                        callback.onSuccess(torrents);
                    }

                    @Override
                    public void onFailure(Exception e) {
                        callback.onFailure(e);
                    }
                });
    }

    public interface EpisodeStreamsCallback {
        void onSuccess(Map<String, Media.Torrent> streams);

        void onFailure(Exception e);
    }

    @Override
    public void cancel() {
        super.cancel();
        cinemetaProvider.cancel();
        torrentioProvider.cancel();
    }

    @Override
    protected void enrichDetails(final ArrayList<Media> formattedData, final Callback callback) {
        if (formattedData.isEmpty() || !(formattedData.get(0) instanceof Show)) {
            super.enrichDetails(formattedData, callback);
            return;
        }

        final Show show = (Show) formattedData.get(0);
        final List<Episode> episodes = new ArrayList<>();
        for (Episode episode : show.episodes) {
            if (episode.season > 0 && episode.episode > 0) {
                episodes.add(episode);
            }
        }
        if (show.imdbId == null || show.imdbId.isEmpty() || episodes.isEmpty()) {
            super.enrichDetails(formattedData, callback);
            return;
        }

        final AtomicInteger remaining = new AtomicInteger(episodes.size());
        final AtomicInteger nextEpisode = new AtomicInteger(0);
        final AtomicBoolean completed = new AtomicBoolean(false);
        // Large shows can have hundreds of episodes. Limit requests so one
        // detail view cannot overwhelm Torrentio or OkHttp's dispatcher.
        int workers = Math.min(4, episodes.size());
        for (int i = 0; i < workers; i++) {
            enrichNextEpisode(show, episodes, formattedData, callback, remaining, nextEpisode, completed);
        }
    }

    private void enrichNextEpisode(final Show show, final List<Episode> episodes,
                                   final ArrayList<Media> formattedData, final Callback callback,
                                   final AtomicInteger remaining, final AtomicInteger nextEpisode,
                                   final AtomicBoolean completed) {
        int index = nextEpisode.getAndIncrement();
        if (index >= episodes.size()) {
            return;
        }
        final Episode episode = episodes.get(index);
        torrentioProvider.getEpisodeStreams(show.imdbId, episode.season, episode.episode,
                new TorrentioProvider.Callback() {
                    @Override
                    public void onSuccess(List<TorrentioProvider.Stream> streams) {
                        try {
                            Map<String, Media.Torrent> torrents = new LinkedHashMap<>();
                            for (TorrentioProvider.Stream stream : streams) {
                                torrents.put(stream.getQuality(), stream.getTorrent());
                            }
                            if (!torrents.isEmpty()) {
                                episode.torrents.clear();
                                episode.torrents.putAll(torrents);
                            }
                        } finally {
                            finishEpisodeEnrichment(show, episodes, formattedData, callback,
                                    remaining, nextEpisode, completed);
                        }
                    }

                    @Override
                    public void onFailure(Exception e) {
                        finishEpisodeEnrichment(show, episodes, formattedData, callback,
                                remaining, nextEpisode, completed);
                    }
                });
    }

    private void finishEpisodeEnrichment(Show show, List<Episode> episodes,
                                         ArrayList<Media> formattedData, Callback callback,
                                         AtomicInteger remaining, AtomicInteger nextEpisode,
                                         AtomicBoolean completed) {
        if (remaining.decrementAndGet() == 0) {
            if (completed.compareAndSet(false, true)) {
                callback.onSuccess(null, formattedData);
            }
            return;
        }
        enrichNextEpisode(show, episodes, formattedData, callback, remaining, nextEpisode, completed);
    }

    @Override
    public ArrayList<Media> getResponseFormattedList(String responseStr, ArrayList<Media> currentList) throws IOException {
        ArrayList<Media> formattedData = currentList;
        List<butter.droid.base.providers.media.response.models.shows.Show> list = mapper.readValue(responseStr, mapper.getTypeFactory().constructCollectionType(List.class, butter.droid.base.providers.media.response.models.shows.Show.class));
        if (!list.isEmpty()) {
            formattedData = new TVResponse(list).formatListForPopcorn(context, currentList, this, getSubsProvider());
        }
        return formattedData;
    }

    @Override
    public ArrayList<Media> getResponseDetailsFormattedList(String responseStr) throws IOException {
        ShowDetails detail = mapper.readValue(responseStr, ShowDetails.class);
        return new TVDetailsReponse().formatDetailForPopcorn(context, detail, this, getSubsProvider());
    }

    @Override
    public List<NavInfo> getNavigation() {
        List<NavInfo> tabs = new ArrayList<>();
        tabs.add(new NavInfo(R.id.tvshow_filter_trending, Filters.Sort.TRENDING, Filters.Order.DESC, ButterApplication.getAppContext().getString(R.string.trending), R.drawable.tvshow_filter_trending));
        tabs.add(new NavInfo(R.id.tvshow_filter_popular_now, Filters.Sort.POPULARITY, Filters.Order.DESC, ButterApplication.getAppContext().getString(R.string.popular), R.drawable.tvshow_filter_popular_now));
        tabs.add(new NavInfo(R.id.tvshow_filter_top_rated, Filters.Sort.RATING, Filters.Order.DESC, ButterApplication.getAppContext().getString(R.string.top_rated), R.drawable.tvshow_filter_top_rated));
        tabs.add(new NavInfo(R.id.tvshow_filter_last_updated, Filters.Sort.DATE, Filters.Order.DESC, ButterApplication.getAppContext().getString(R.string.last_updated), R.drawable.tvshow_filter_last_updated));
        tabs.add(new NavInfo(R.id.tvshow_filter_year, Filters.Sort.YEAR, Filters.Order.DESC, ButterApplication.getAppContext().getString(R.string.year), R.drawable.tvshow_filter_year));
        tabs.add(new NavInfo(R.id.tvshow_filter_a_to_z, Filters.Sort.ALPHABET, Filters.Order.DESC, ButterApplication.getAppContext().getString(R.string.a_to_z), R.drawable.tvshow_filter_a_to_z));
        return tabs;
    }


    @Override
    public List<Genre> getGenres() {
        return CinemetaProvider.genres(false);
    }
}
