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

import butter.droid.base.BuildConfig;
import butter.droid.base.ButterApplication;
import butter.droid.base.R;
import butter.droid.base.content.preferences.Prefs;
import butter.droid.base.manager.updater.DhtManager;
import butter.droid.base.providers.media.models.Genre;
import butter.droid.base.providers.media.models.Media;
import butter.droid.base.providers.media.response.MovieResponse;
import butter.droid.base.providers.media.response.models.movies.Movie;
import butter.droid.base.providers.subs.SubsProvider;
import butter.droid.base.utils.LocaleUtils;
import butter.droid.base.utils.PrefUtils;
import okhttp3.OkHttpClient;

public class MoviesProvider extends MediaProvider {

    private final CinemetaProvider cinemetaProvider;
    private final TorrentioProvider torrentioProvider;

    public MoviesProvider(Context context, OkHttpClient client, ObjectMapper mapper, DhtManager dhtManager, @Nullable SubsProvider subsProvider) {
        super(context, client, mapper, dhtManager, subsProvider, BuildConfig.MOVIE_URLS, "movies/", "movie/", 0);
        cinemetaProvider = new CinemetaProvider(context, client, mapper);
        torrentioProvider = new TorrentioProvider(context, client, mapper);
    }

    @Override
    public void getList(final ArrayList<Media> existingList, final Filters filters, final Callback callback) {
        cinemetaProvider.getCatalog(true, filters, new CinemetaProvider.Callback() {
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
        if (currentList == null || index == null || index < 0 || index >= currentList.size()) {
            super.getDetail(currentList, index, callback);
            return;
        }
        cinemetaProvider.getMovie(currentList.get(index).videoId, new CinemetaProvider.Callback() {
            @Override
            public void onSuccess(ArrayList<Media> items) {
                enrichDetails(items, callback);
            }

            @Override
            public void onFailure(Exception e) {
                callback.onFailure(e);
            }
        });
    }

    @Override
    public void cancel() {
        super.cancel();
        cinemetaProvider.cancel();
        torrentioProvider.cancel();
    }

    @Override
    protected void enrichDetails(final ArrayList<Media> formattedData, final Callback callback) {
        if (formattedData.isEmpty() || !(formattedData.get(0) instanceof butter.droid.base.providers.media.models.Movie)) {
            super.enrichDetails(formattedData, callback);
            return;
        }

        final butter.droid.base.providers.media.models.Movie movie =
                (butter.droid.base.providers.media.models.Movie) formattedData.get(0);
        torrentioProvider.getMovieStreams(movie.imdbId, new TorrentioProvider.Callback() {
            @Override
            public void onSuccess(List<TorrentioProvider.Stream> streams) {
                Map<String, Media.Torrent> torrents = new LinkedHashMap<>();
                for (TorrentioProvider.Stream stream : streams) {
                    torrents.put(stream.getQuality(), stream.getTorrent());
                }
                if (!torrents.isEmpty()) {
                    movie.torrents.clear();
                    movie.torrents.put(contentLocale(), torrents);
                }
                callback.onSuccess(null, formattedData);
            }

            @Override
            public void onFailure(Exception e) {
                // Keep the catalog API torrents when Torrentio is unavailable.
                callback.onSuccess(null, formattedData);
            }
        });
    }

    private String contentLocale() {
        String systemLanguage = ButterApplication.getSystemLanguage();
        String contentLanguage = PrefUtils.get(context, Prefs.CONTENT_LOCALE, systemLanguage);
        return LocaleUtils.toLocale(contentLanguage).getLanguage();
    }

    @Override
    public ArrayList<Media> getResponseFormattedList(String responseStr, ArrayList<Media> currentList) throws IOException {
        ArrayList<Media> formattedData = currentList;
        List<Movie> list = mapper.readValue(responseStr, mapper.getTypeFactory().constructCollectionType(List.class, Movie.class));
        if (!list.isEmpty()) {
            formattedData = new MovieResponse(list).formatListForPopcorn(context, currentList, this, getSubsProvider());
        }
        return formattedData;
    }

    @Override
    public ArrayList<Media> getResponseDetailsFormattedList(String responseStr) throws IOException {
        ArrayList<Movie> formattedData = new ArrayList<>();
        Movie detail = mapper.readValue(responseStr, Movie.class);
        formattedData.add(detail);
        return new MovieResponse(formattedData).formatListForPopcorn(context, new ArrayList<>(), this, getSubsProvider());
    }

    @Override
    public int getLoadingMessage() {
        return R.string.loading_movies;
    }

    @Override
    public List<NavInfo> getNavigation() {
        List<NavInfo> tabs = new ArrayList<>();
        tabs.add(new NavInfo(R.id.movie_filter_trending, Filters.Sort.TRENDING, Filters.Order.DESC, ButterApplication.getAppContext().getString(R.string.trending), R.drawable.movie_filter_trending));
        tabs.add(new NavInfo(R.id.movie_filter_popular_now, Filters.Sort.POPULARITY, Filters.Order.DESC, ButterApplication.getAppContext().getString(R.string.popular), R.drawable.movie_filter_popular_now));
        tabs.add(new NavInfo(R.id.movie_filter_top_rated, Filters.Sort.RATING, Filters.Order.DESC, ButterApplication.getAppContext().getString(R.string.top_rated), R.drawable.movie_filter_top_rated));
        tabs.add(new NavInfo(R.id.movie_filter_release_date, Filters.Sort.DATE, Filters.Order.DESC, ButterApplication.getAppContext().getString(R.string.release_date), R.drawable.movie_filter_release_date));
        tabs.add(new NavInfo(R.id.movie_filter_year, Filters.Sort.YEAR, Filters.Order.DESC, ButterApplication.getAppContext().getString(R.string.year), R.drawable.movie_filter_year));
        tabs.add(new NavInfo(R.id.movie_filter_a_to_z, Filters.Sort.ALPHABET, Filters.Order.ASC, ButterApplication.getAppContext().getString(R.string.a_to_z), R.drawable.movie_filter_a_to_z));
        return tabs;
    }

    @Override
    public List<Genre> getGenres() {
        return CinemetaProvider.genres(true);
    }
}
